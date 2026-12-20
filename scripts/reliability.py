"""Integration checks. Only a fresh disposable MySQL instance is ever written."""
import argparse, concurrent.futures, contextlib, http.cookiejar, json, os, secrets
import signal, socket, statistics, subprocess as sp, tempfile, time, urllib.request
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
WS = ROOT / 'airport-shuttle-ws'

def free_port():
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        return sock.getsockname()[1]

@contextlib.contextmanager
def process(cmd, log, **kw):
    with open(log, 'ab') as stream:
        proc = sp.Popen(cmd, stdout=stream, stderr=sp.STDOUT, **kw)
        try:
            yield proc
        finally:
            if proc.poll() is None:
                proc.terminate()
                try:
                    proc.wait(timeout=40)
                except sp.TimeoutExpired:
                    proc.kill()
                    proc.wait()
            if proc.returncode not in (0,143,-15):
                print(Path(log).read_text(errors='replace')[-1200:])

def wait_for(proc, check):
    for _ in range(150):
        if proc.poll() is not None:
            raise RuntimeError('Process exited before ready')
        try:
            if check(): return
        except (OSError, sp.CalledProcessError):
            pass
        time.sleep(.4)
    raise RuntimeError('Startup timed out')

@contextlib.contextmanager
def database(tmp, network=False):
    password=secrets.token_hex(20)
    init=tmp/'init.sql'
    init.write_text("ALTER USER 'root'@'localhost' IDENTIFIED BY '"+password+"';\nCREATE DATABASE airport_shuttle_test;\n")
    port=free_port()
    cmd=['mysqld','--no-defaults','--datadir='+str(tmp/'mysql'),'--mysqlx=OFF','--socket='+str(tmp/'db.sock')]
    with open(tmp/'db.log','wb') as log:
        sp.run(cmd+['--initialize-insecure'],stdout=log,stderr=log,check=True)
    options=['--bind-address=127.0.0.1','--port='+str(port)] if network else ['--skip-networking']
    env=dict(os.environ,MYSQL_PWD=password,DB_PASSWORD=password,DB_USER='root',TEST_DB_PORT=str(port))
    mysql=['mysql','--no-defaults','--socket='+str(tmp/'db.sock'),'-uroot','-BN','airport_shuttle_test']
    def sql(query):
        return sp.check_output(mysql+['-e',query],env=env,stderr=sp.PIPE,text=True).strip()
    with process(cmd+options+['--init-file='+str(init)],tmp/'db.log') as proc:
        wait_for(proc,lambda: sql('SELECT 1')=='1')
        if network and sql('SELECT @@port')!=str(port): raise RuntimeError('Wrong test server')
        yield env,mysql,sql

def session(url, name, password, index=None):
    client=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    role='DISPATCHER' if name=='dispatch' else name.upper()
    client.addheaders=[('X-Shuttle-Role',role),('X-Shuttle-Request','1'),('Content-Type','application/json')]
    identity=name if index is None else name+str(index)
    payload=json.dumps(dict(email=identity+'@shuttle.local',password=password)).encode()
    with client.open(urllib.request.Request(url+'/auth/login',payload,{'Content-Type':'application/json'}),timeout=12) as response:
        assert json.load(response)['role']==role
    return client

def measure(url,env,workers,rounds):
    names=[['passenger','driver','passenger','dispatch'][i%4] for i in range(workers)]
    clients=[session(url,name,env['DEMO_PASSWORD'],i) for i,name in enumerate(names)]
    def task(i):
        path='/trips/queue?status=active&size=5' if names[i]=='dispatch' else '/trips'
        times=[]
        for j in range(rounds):
            start=time.perf_counter()
            with clients[i].open(url+('/notifications' if j%3==2 else path),timeout=15) as response:
                data=json.load(response)
                if isinstance(data,dict): assert len(data['content'])<=5
            times.append((time.perf_counter()-start)*1000)
        return times
    with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
        start=time.perf_counter()
        times=sorted(ms for batch in pool.map(task,range(workers)) for ms in batch)
        seconds=time.perf_counter()-start
    print(f'{workers} sessions, {len(times)} reads, {len(times)/seconds:.1f} req/s, median {statistics.median(times):.1f} ms, p95 {times[int(.95*len(times))-1]:.1f} ms',flush=True)

def check_recovery(tmp, env, url):
    jar=next((WS/'target').glob('*.jar'))
    command=['/bin/bash',str(ROOT/'scripts/supervise-backend.sh'),'java',str(jar)]
    def ready():
        with urllib.request.urlopen(url+'/health',timeout=2) as response:
            return response.status==200
    with process(command,tmp/'recovery.log',env=env,cwd=WS) as supervisor:
        def child():
            # Only target the single JVM directly owned by this disposable supervisor.
            return int(sp.check_output(['pgrep','-P',str(supervisor.pid),'-x','java'],text=True).strip())
        wait_for(supervisor,ready)
        old=child()
        start=time.monotonic()
        os.kill(old,signal.SIGKILL)
        wait_for(supervisor,lambda: ready() and child()!=old)
        print('Recovered test JVM in %.1fs'%(time.monotonic()-start),flush=True)
    time.sleep(2.5)
    try:
        ready()
    except OSError:
        return
    raise RuntimeError('Test JVM unexpectedly running after intentional stop')

def exercise(args):
    with tempfile.TemporaryDirectory(dir='/tmp') as path:
        tmp=Path(path)
        with database(tmp,True) as (env,mysql,sql):
            port=free_port()
            env.update(PORT=str(port), BIND_ADDRESS='127.0.0.1',SEED_DEMO='true',DEMO_PASSWORD=secrets.token_hex(20),
                       EMAIL_ENABLED='false',SMS_ENABLED='false',SHUTTLE_LOG=str(tmp/'app.log'),DB_POOL_MIN='2',
                       DB_URL='jdbc:mysql://127.0.0.1:'+env['TEST_DB_PORT']+'/airport_shuttle_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true')
            url=f'http://127.0.0.1:{port}/api'
            if args.tests:
                sp.run(['mvn','-q','test'],cwd=WS,env=env,check=True)
            if args.recovery:
                check_recovery(tmp,env,url)
            for index,limit in enumerate(args.pools):
                env['DB_POOL_MAX']=str(limit)
                jar=next((WS/'target').glob('*.jar'))
                with process(['java','-Xmx384m','-jar',str(jar)],tmp/'server.log',env=env,cwd=WS) as proc:
                    wait_for(proc,lambda: urllib.request.urlopen(url+'/health',timeout=2).status==200)
                    if index==0:
                        wait_for(proc,lambda: sql("SELECT COUNT(*) FROM users WHERE email IN ('passenger@shuttle.local','driver@shuttle.local','dispatch@shuttle.local')")=="3")
                        sql("""INSERT INTO trips(passenger_id,driver_id,pickup_id,destination_id,flight,pickup_at,
                            passengers,bags,fare_cents,status,completed_at,request_key)
                            WITH RECURSIVE n AS (SELECT 0 i UNION ALL SELECT i+1 FROM n WHERE i<99)
                            SELECT p.id,d.id,4,1,'',NOW()-INTERVAL a.i DAY,1,0,1000,
                            IF(a.i=0 AND b.i<10,'ASSIGNED','COMPLETED'),IF(a.i=0 AND b.i<10,NULL,NOW()-INTERVAL a.i DAY),
                            CONCAT('test-',a.i,'-',b.i) FROM n a CROSS JOIN n b CROSS JOIN users p CROSS JOIN users d
                            WHERE p.email='passenger@shuttle.local' AND d.email='driver@shuttle.local'""")
                        for i in range(max(args.sessions,4)):
                            name=['passenger','driver','passenger','dispatch'][i%4]
                            sql(f"""INSERT INTO users(name,email,password_hash,role)
                                SELECT 'Fixture {i}','{name}{i}@shuttle.local',password_hash,role
                                FROM users WHERE email='{name}@shuttle.local'""")
                        sql("""INSERT INTO trips(passenger_id,driver_id,pickup_id,destination_id,
                            flight,pickup_at,passengers,bags,fare_cents,status,request_key)
                            SELECT p.id,d.id,4,1,'',NOW(),1,0,1000,'ASSIGNED',CONCAT('live-',d.id)
                            FROM users p JOIN users d ON d.role='DRIVER' AND d.name LIKE 'Fixture %'
                            WHERE p.role='PASSENGER' AND p.name LIKE 'Fixture %'""")
                        plan=sql("EXPLAIN SELECT id FROM trips WHERE driver_id=3 AND status='COMPLETED' AND completed_at>=CURRENT_DATE AND completed_at<CURRENT_DATE+INTERVAL 1 DAY ORDER BY completed_at,id LIMIT 5")
                        print('Completion lookup:',plan,flush=True)
                        print('Fixture rides:',sql('SELECT COUNT(*) FROM trips'),flush=True)
                    print('Pool limit',limit,flush=True)
                    measure(url,env,4,6)
                    measure(url,env,args.sessions,args.rounds)
                    admin=session(url,'dispatch',env['DEMO_PASSWORD'])
                    metrics=json.load(admin.open(url+'/operations/metrics'))
                    print(metrics,flush=True)
                    assert metrics['serverErrors']==0 and metrics['poolLimit']==limit
            print('Temporary server and database checks passed.')

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--recovery',action='store_true')
    parser.add_argument('--tests',action='store_true')
    parser.add_argument('--pools',type=int,nargs='+',default=[5,8])
    parser.add_argument('--sessions',type=int,default=20)
    parser.add_argument('--rounds',type=int,default=24)
    exercise(parser.parse_args())
