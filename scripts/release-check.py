"""Exercise the built release behind a private TLS proxy and a fresh MySQL server."""
import datetime, threading, http.server, time
import argparse, concurrent.futures, http.client, json, sys, re, secrets, shutil, ssl
import subprocess as sp, tempfile, urllib.request
from pathlib import Path
from reliability import ROOT, WS, database, free_port, process, wait_for

class RoutingFixture(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        route=dict(distance=3500,duration=300,geometry=dict(coordinates=[[-8,12.5],[-8,12.6]]))
        body=json.dumps(dict(code='Ok',routes=[route])).encode()
        self.send_response(200)
        self.send_header('Content-Type','application/json')
        self.send_header('Content-Length',str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self,*args):
        pass

def concurrency(front,context,env):
    def call(role,method,path,body,cookie=''):
        c=http.client.HTTPSConnection('127.0.0.1',front,context=context,timeout=12)
        headers={'Content-Type':'application/json','X-Shuttle-Request':'1','X-Shuttle-Role':role,'Cookie':cookie}
        c.request(method,'/api/'+path,json.dumps(body) if body else None,headers)
        r=c.getresponse()
        raw=r.read()
        data=json.loads(raw) if raw else None
        c.close()
        if path=='auth/login':
            assert r.status==200
            header=r.getheader('Set-Cookie')
            assert 'secure' in header.lower() and 'httponly' in header.lower()
            return header.split(';')[0]
        return r.status,data
    def login(name,role):
        return call(role,'POST','auth/login',dict(email=name+'@shuttle.local',password=env['DEMO_PASSWORD']))
    riders=[login('passenger','PASSENGER') for _ in range(2)]
    operators=[login('dispatch','DISPATCHER') for _ in range(2)]
    status,roster=call('DISPATCHER','GET','drivers?summary=true',None,operators[0])
    assert status==200 and 'email' not in roster[0]
    driver_cookie=login('driver','DRIVER')
    assert call('DRIVER','PUT','availability/preference',dict(enabled=True),driver_cookie)[0]==200
    assert call('DRIVER','PUT','availability',dict(status='ONLINE',position=dict(lat=12.65,lng=-8.01)),driver_cookie)[0]==200
    assert call('DRIVER','PUT','availability/location',dict(lat=12.65,lng=-8.01),driver_cookie)[0]==200
    driver=call('DRIVER','GET','auth/me',None,driver_cookie)[1]['id']
    pickup=datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(hours=2)
    body=dict(paymentMethod="CASH",pickupId=4,destinationId=1,flight='',pickupAt=pickup.isoformat(),passengers=1,bags=0,notes='',requestKey=secrets.token_hex(16))
    def book(i):
        return call('PASSENGER','POST','trips',body,riders[i])
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        original=list(pool.map(book,[0,1]))
        assert [x[0] for x in original]==[200,200] and original[0][1]['id']==original[1][1]['id'],original[0][0]
        body.update(requestKey=secrets.token_hex(16),pickupAt=(pickup+datetime.timedelta(minutes=5)).isoformat())
        rides=[original[0][1],book(1)[1]]
        barrier=threading.Barrier(2,timeout=10)
        def assign(i):
            trip=rides[i]
            barrier.wait()
            return call('DISPATCHER','PUT','trips/'+str(trip['id'])+'/assignment',
                        dict(driverId=driver,version=trip['version']),operators[i])[0]
        codes=sorted(pool.map(assign,[0,1]))
        assert codes==[200,409],codes
    print('Concurrent replay returned one trip and only one overlapping assignment succeeded',flush=True)

    # Check the real background worker without a dashboard open.
    def toggle(enabled):
        assert call('DISPATCHER','PUT','trips/auto-assign',dict(enabled=enabled),operators[0])[0]==200
    toggle(True)
    body.update(requestKey=secrets.token_hex(16),pickupAt=(pickup+datetime.timedelta(days=1)).isoformat())
    status,ride=book(0)
    assert status==200
    path='trips/'+str(ride['id'])
    for _ in range(20):
        time.sleep(.5)
        status,ride=call('PASSENGER','GET',path,None,riders[0])
        if status==200 and ride['status']=='ASSIGNED':
            break
    assert ride['driverId']==driver and ride['version']==1
    toggle(False)
    assert call('PASSENGER','PUT',path+'/status',dict(status='CANCELLED',version=1),riders[0])[0]==200
    print('Background assignment verified without an open dashboard',flush=True)

def config(tmp,env,port):
    cert=tmp/'cert.pem'
    key=tmp/'key.pem'
    sp.run(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=localhost',
            '-addext','subjectAltName=IP:127.0.0.1,DNS:localhost','-keyout',key,'-out',cert],
           check=True,stderr=sp.DEVNULL)
    text=(ROOT/'deploy_airport_shuttle.sh').read_text()
    def render(name):
        template=text.split('cat > "$STAGING/'+name+'" <<EOF\n')[1].split('\nEOF')[0]
        return sp.check_output(['bash','-c','shell_quote(){ printf "%q" "$1"; }; cat <<EOF\n'+template+'\nEOF'],env=env,text=True)
    sp.run(['bash','-n'],input=render('start-backend.sh'),text=True,check=True)
    conf=render('airport-shuttle.conf')
    conf=re.sub(r'^    listen \[::\].*$', '',conf,flags=re.M)
    plain=free_port()
    conf=conf.replace('listen 80;',f'listen 127.0.0.1:{plain};').replace('listen 443 ssl;',f'listen 127.0.0.1:{port} ssl;')
    conf=conf.replace('/usr/local/etc/nginx/cert.pem',str(cert)).replace('/usr/local/etc/nginx/cert.key',str(key))
    listeners=re.findall(r'^\s*listen (.*);',conf,re.M)
    assert len(listeners)==2 and all(x.startswith('127.0.0.1:') for x in listeners)
    mime=next(Path(path) for path in ('/opt/homebrew/etc/nginx/mime.types','/usr/local/etc/nginx/mime.types','/etc/nginx/mime.types') if Path(path).exists())
    (tmp/'nginx.conf').write_text(f'pid {tmp}/nginx.pid; error_log {tmp}/nginx.log; events {{}} http {{ access_log off; include {mime};\n'+conf+'\n}')
    return plain,ssl.create_default_context(cafile=str(cert))

def check_front(tmp,env):
    front=free_port()
    env.update(NGINX_ROOT=str(ROOT/'dist'),BACKEND_PORT=env['PORT'],SERVER_NAME='localhost',FRONT=str(front),
               REMOTE_ROOT=str(tmp),JAVA_BIN=shutil.which('java'))
    plain,context=config(tmp,env,front)
    launch=['nginx','-p',str(tmp)+'/', '-c',str(tmp/'nginx.conf'),'-g','daemon off;']
    sp.run(launch+['-t'],check=True)
    with process(launch,tmp/'nginx.out') as nginx:
        def get(path):
            req=urllib.request.Request('https://127.0.0.1:'+str(front)+path,headers={'Accept-Encoding':'gzip'})
            return urllib.request.urlopen(req,context=context,timeout=5)
        wait_for(nginx,lambda:get('/api/health').status==200)
        c=http.client.HTTPConnection('127.0.0.1',plain,timeout=5)
        c.request('GET','/driver/')
        redirect=c.getresponse()
        assert redirect.status==308 and redirect.getheader('location')=='https://localhost/driver/'
        c.close()
        for role in ['dispatcher','passenger','driver']:
            response=get('/'+role+'/settings')
            assert 'no-cache' in response.headers['Cache-Control']
            html=response.read()
            if response.headers.get('Content-Encoding')=='gzip':
                import gzip
                html=gzip.decompress(html)
            main=re.search(rb'src="(main-[A-Z0-9]+.js)"',html)[1].decode()
            asset=get('/'+role+'/'+main)
            assert 'immutable' in asset.headers['Cache-Control'] and asset.headers['Content-Encoding']=='gzip'
        print('HTTPS, redirect, compression and cache headers passed',flush=True)
        concurrency(front,context,env)
        sp.run(['node','scripts/mobile-check.cjs'],cwd=ROOT,env=env,check=True)

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--previous',type=Path)
    args=parser.parse_args()
    with tempfile.TemporaryDirectory(dir='/tmp') as path:
        tmp=Path(path)
        with database(tmp,True) as (env,mysql,sql), http.server.ThreadingHTTPServer(('127.0.0.1',0),RoutingFixture) as router:
            threading.Thread(target=router.serve_forever,daemon=True).start()
            port=free_port()
            env.update(PORT=str(port),BIND_ADDRESS='127.0.0.1',SEED_DEMO='true',DEMO_PASSWORD=secrets.token_hex(18),
                       EMAIL_ENABLED='false',SMS_ENABLED='false',SHUTTLE_LOG=str(tmp/'app.log'),COOKIE_SECURE='true',
                       SHUTTLE_ROUTING_URL=f'http://127.0.0.1:{router.server_port}',
                       DB_URL='jdbc:mysql://127.0.0.1:'+env['TEST_DB_PORT']+'/airport_shuttle_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true')
            jar=next((WS/'target').glob('*.jar'))
            url=f'http://127.0.0.1:{port}/api/health'
            previous=args.previous.resolve() if args.previous else None
            for stage in (['old','upgrade','rollback','restore'] if previous else ['upgrade']):
                artifact=previous if stage in ('old','rollback') else jar
                with process(['java','-Xmx384m','-jar',str(artifact)],tmp/'app.out',env=env,cwd=WS) as proc:
                    wait_for(proc,lambda:urllib.request.urlopen(url,timeout=2).status==200)
                    assert sql('SELECT COUNT(*) FROM flyway_schema_history WHERE success=0')=='0'
                    if stage=='old':
                        sql("UPDATE users SET phone='5550101' WHERE email='driver@shuttle.local'")
                    if previous:
                        assert sql("SELECT phone FROM users WHERE email='driver@shuttle.local'")=='5550101'
                    print(stage,'healthy',flush=True)
                    if stage=='upgrade':
                        # Bootstrap only a new fixture inside the temporary database.
                        sql("UPDATE users SET dispatch_access='MANAGER' WHERE role='DISPATCHER'")
                        sql("INSERT INTO users(name,email,password_hash,role) SELECT 'Fixture','admin@example.invalid',password_hash,'DISPATCHER' FROM users WHERE email='dispatch@shuttle.local'")
                        setup=[sys.executable,'-B',str(ROOT/'scripts/first-admin.py'),'admin@example.invalid']
                        sp.run(setup,env=env,check=True)
                        assert sp.run(setup,env=env,capture_output=True).returncode!=0
                        assert sql("SELECT COUNT(*) FROM users WHERE dispatch_access='ADMINISTRATOR' AND role='DISPATCHER'")=='1'
                        sql("UPDATE users SET dispatch_access='ADMINISTRATOR' WHERE email='dispatch@shuttle.local'")
                        sql("INSERT INTO vehicle_documents(vehicle_id,uploaded_by,request_id,description,file_name,content_type,content) SELECT vehicle_id,id,UUID(),'Insurance','test.pdf','application/pdf','a' FROM users WHERE email='driver@shuttle.local'")
                        check_front(tmp,env)

if __name__=='__main__': main()
