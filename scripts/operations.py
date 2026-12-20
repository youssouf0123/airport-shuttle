"""Local Mac operations. Restore drills always use a new socket-only MySQL server."""
import datetime, gzip, json, os, plistlib, re, shutil, subprocess as sp, sys
import tempfile, time, urllib.request
from pathlib import Path
from urllib.parse import urlparse
from reliability import ROOT, database

os.umask(0o077)
STATE=ROOT/'.runtime'
STATE.mkdir(exist_ok=True)
CONFIG={}
if (ROOT/'.env').is_file():
    for line in (ROOT/'.env').read_text().splitlines():
        key,sep,value=line.partition('=')
        if sep and key.isupper(): CONFIG[key]=value
CONFIG.update(os.environ)
BACKUPS=Path(CONFIG.get('SHUTTLE_BACKUPS',STATE/'backups')).expanduser()
LOG=Path(CONFIG.get('SHUTTLE_LOG',STATE/'application.log'))
if not LOG.is_absolute(): LOG=ROOT/'airport-shuttle-ws'/LOG

def alert(message):
    with (STATE/'alerts.log').open('a') as stream:
        print(datetime.datetime.now().isoformat(),message,file=stream)
    if sys.platform=='darwin':
        sp.run(['osascript','-e','display notification "'+message+'" with title "Airport Shuttle"'],timeout=10)

def watch():
    state=STATE/'health.json'
    last=json.loads(state.read_text()) if state.exists() else {}
    try:
        with urllib.request.urlopen('http://127.0.0.1:'+CONFIG.get('PORT','8088')+'/api/health',timeout=7) as r:
            healthy=json.load(r).get('status')=='ok'
    except (OSError, ValueError):
        healthy=False
    failures=0 if healthy else last.get('failures',0)+1
    if failures==3: alert('Local API or database unavailable for three checks')
    if healthy and last.get('failures',0)>=3: alert('Local API and database recovered')
    if LOG.exists():
        with LOG.open('rb') as log:
            stat=os.fstat(log.fileno())
            pos=last.get('offset',stat.st_size)
            if last.get('inode',stat.st_ino)!=stat.st_ino or pos>stat.st_size: pos=0
            log.seek(pos)
            issues=set()
            for line in log:
                if b'SHUTTLE_ALERT' not in line: continue
                if b'payment' in line.lower(): issues.add('payments')
                elif b'audit' in line.lower(): issues.add('audit')
                else: issues.add('service')
            last.update(offset=log.tell(),inode=stat.st_ino)
            for kind,message in {
                'payments':'Review failed or overdue payments and refunds in Dispatcher',
                'audit':'Audit logging failed. Check the database and application log',
                'service':'Check routing, database pressure or API errors in the application log'
            }.items():
                if kind in issues and time.time()-last.get(kind,0)>300:
                    alert(message)
                    last[kind]=time.time()
    last.update(failures=failures,checked=int(time.time()))
    temp=state.with_suffix('.tmp')
    temp.write_text(json.dumps(last))
    temp.replace(state)

def verify(archive):
    with tempfile.TemporaryDirectory(dir='/tmp') as path:
        with database(Path(path)) as (env,mysql,sql):
            with gzip.open(archive,'rb') as source, tempfile.TemporaryFile() as errors:
                with sp.Popen(mysql+['--binary-mode'],env=env,stdin=sp.PIPE,stderr=errors) as client:
                    with client.stdin: shutil.copyfileobj(source,client.stdin)
                    if client.wait(): raise RuntimeError('Restore failed')
            for table in ['users','trips','driver_payouts','trip_transactions','company_expenses','vehicles','flyway_schema_history']:
                int(sql('SELECT COUNT(*) FROM '+table))
            if int(sql('SELECT COUNT(*) FROM trips t LEFT JOIN users u ON u.id=t.passenger_id WHERE u.id IS NULL')):
                raise RuntimeError('Orphaned rides after restore')
            for table in ['SPRING_SESSION','SPRING_SESSION_ATTRIBUTES','auth_action_tokens']:
                if int(sql('SELECT COUNT(*) FROM '+table)): raise RuntimeError('Session data in backup')
            if sql("SELECT COUNT(*) FROM flyway_schema_history WHERE success=0")!='0':
                raise RuntimeError('Failed migrations in restored database')
            if sql("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='operation_audit'")=='1':
                int(sql('SELECT COUNT(*) FROM operation_audit'))
                int(sql('SELECT COUNT(dispatch_access) FROM users'))
            print('Restore verified on temporary MySQL:',archive.name)

def backup():
    url=urlparse(CONFIG.get('DB_URL','jdbc:mysql://127.0.0.1:3306/airport_shuttle').removeprefix('jdbc:'))
    name=url.path.lstrip('/')
    if url.scheme!='mysql' or url.hostname not in ('localhost','127.0.0.1') or not re.fullmatch('[a-zA-Z0-9_]+',name):
        raise ValueError('A local MySQL database is required')
    BACKUPS.mkdir(mode=0o700,parents=True,exist_ok=True)
    if BACKUPS.stat().st_mode & 0o077: raise PermissionError('Use a private backup directory (0700)')
    env=dict(os.environ,MYSQL_PWD=CONFIG['DB_PASSWORD'])
    base=['mysqldump','--no-defaults','--host=127.0.0.1','--port='+str(url.port or 3306),
          '--user='+CONFIG.get('DB_USER','airport_shuttle'),'--single-transaction','--quick',
          '--no-tablespaces','--set-gtid-purged=OFF','--hex-blob','--skip-lock-tables']
    omitted=['--ignore-table='+name+'.'+table for table in ['SPRING_SESSION','SPRING_SESSION_ATTRIBUTES','auth_action_tokens']]
    target=BACKUPS/time.strftime('shuttle-%Y%m%d-%H%M%S.sql.gz')
    with tempfile.TemporaryDirectory(dir=BACKUPS) as folder:
        temp=Path(folder)/target.name
        with gzip.open(temp,'wb',compresslevel=5) as out:
            for options in [['--no-data'],['--no-create-info','--skip-triggers',*omitted]]:
                with sp.Popen(base+options+[name],stdout=sp.PIPE,env=env) as proc:
                    shutil.copyfileobj(proc.stdout,out)
                    if proc.wait(): raise RuntimeError('Database dump failed')
        verify(temp)
        os.link(temp,target)
    for old in sorted(BACKUPS.glob('shuttle-????????-??????.sql.gz'))[:-14]:
        if re.fullmatch(r'shuttle-\d{8}-\d{6}\.sql\.gz',old.name): old.unlink()

def schedule(install):
    domain='gui/'+str(os.getuid())
    for task,schedule in [('watch',{'StartInterval':60,'RunAtLoad':True}),
                          ('backup',{'StartCalendarInterval':{'Hour':3,'Minute':15}})]:
        label='com.airportshuttle.local.'+task
        dest=Path.home()/'Library'/'LaunchAgents'/(label+'.plist')
        dest.parent.mkdir(exist_ok=True)
        args=[sys.executable,'-B',str(Path(__file__).resolve()),task]
        if dest.exists():
            if plistlib.loads(dest.read_bytes()).get('ProgramArguments',[None]*3)[2]!=args[2]:
                raise RuntimeError('Existing agent belongs to another installation')
            sp.run(['launchctl','bootout',domain+'/'+label],stderr=sp.DEVNULL)
            dest.unlink()
        if install:
            dest.write_bytes(plistlib.dumps(dict(Label=label,ProgramArguments=args,WorkingDirectory=str(ROOT),
                EnvironmentVariables={'PATH':'/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin'},
                StandardErrorPath=str(STATE/'operations.log'),**schedule)))
            sp.run(['launchctl','bootstrap',domain,str(dest)],check=True)

if __name__=='__main__':
    cmd=sys.argv[1]
    if cmd=='backup':
        try: backup()
        except Exception:
            alert('Database backup or restore drill failed. Previous backups retained.')
            raise
    elif cmd=='verify': verify(sorted(BACKUPS.glob('shuttle-*.sql.gz'))[-1])
    elif cmd=='watch': watch()
    elif cmd in ('install','uninstall'): schedule(cmd=='install')
    else: raise SystemExit('Use backup, verify, watch, install or uninstall')
