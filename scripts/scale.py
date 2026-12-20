"""Disposable loopback benchmark. Never connects to the workspace database."""
import argparse, asyncio, concurrent.futures, json, re, secrets, statistics, subprocess, tempfile, time
from pathlib import Path
from urllib.request import Request, urlopen
from reliability import database, free_port, process, wait_for, WS

def seed(sql, batches):
    sql("""INSERT INTO users(name,email,password_hash,role)
        WITH RECURSIVE n AS (SELECT 0 i UNION ALL SELECT i+1 FROM n WHERE i<499)
        SELECT CONCAT('Fixture ',i),CONCAT('scale',i,'@shuttle.local'),password_hash,role
        FROM n JOIN users ON email=CASE MOD(i,10) WHEN 0 THEN 'dispatch@shuttle.local'
        WHEN 1 THEN 'driver@shuttle.local' WHEN 2 THEN 'driver@shuttle.local'
        WHEN 3 THEN 'driver@shuttle.local' ELSE 'passenger@shuttle.local' END""")
    for batch in range(batches):
        sql(f"""INSERT INTO trips(passenger_id,driver_id,pickup_id,destination_id,flight,pickup_at,
            passengers,bags,fare_cents,status,completed_at,request_key)
            WITH RECURSIVE n AS (SELECT 0 i UNION ALL SELECT i+1 FROM n WHERE i<199),
            seq AS (SELECT a.i*100+b.i+{batch*20000} j FROM n a JOIN n b ON b.i<100)
            SELECT p.id,d.id,4,1,'',CURRENT_DATE-INTERVAL (1+MOD(j,730)) DAY,1,0,1000,
            'COMPLETED',CURRENT_DATE-INTERVAL (1+MOD(j,730)) DAY,CONCAT('perf-',j)
            FROM seq JOIN users p ON p.email=CONCAT('scale',FLOOR(MOD(j,300)/6)*10+4+MOD(j,6),'@shuttle.local')
            JOIN users d ON d.email=CONCAT('scale',FLOOR(MOD(j,150)/3)*10+1+MOD(j,3),'@shuttle.local')""")
        if batch%10==9: print('Seeded',20000*(batch+1),flush=True)
    sql("""INSERT INTO trips(passenger_id,driver_id,pickup_id,destination_id,flight,pickup_at,
        passengers,bags,fare_cents,status,request_key)
        SELECT p.id,d.id,4,1,'',NOW(),1,0,1000,'ASSIGNED',CONCAT('live-',p.id)
        FROM users p JOIN users d ON d.email=CONCAT('scale',FLOOR(SUBSTRING_INDEX(p.name,' ',-1)/10)*10+
        1+MOD(SUBSTRING_INDEX(p.name,' ',-1),3),'@shuttle.local') WHERE p.name LIKE 'Fixture %' AND p.role='PASSENGER'""")
    sql('ANALYZE TABLE trips')
    print('Queue plan:',sql("EXPLAIN SELECT id FROM trips WHERE status NOT IN ('COMPLETED','CANCELLED') ORDER BY pickup_at,id LIMIT 5"))
    print('Trips',sql('SELECT COUNT(*) FROM trips'),flush=True)

def login(port,password,i):
    role=['DISPATCHER','DRIVER','DRIVER','DRIVER'][i%10] if i%10<4 else 'PASSENGER'
    payload=json.dumps(dict(email=f'scale{i}@shuttle.local',password=password)).encode()
    req=Request(f'http://127.0.0.1:{port}/api/auth/login',payload,{'Content-Type':'application/json','X-Shuttle-Role':role,'X-Shuttle-Request':'1'})
    with urlopen(req,timeout=20) as r:
        assert json.load(r)['role']==role
        return role,r.headers['Set-Cookie'].split(';')[0]

async def burst(port,clients,rounds,live=False,split=False):
    async def read(role,cookie,j):
        path='/trips/queue?status=active&size=5' if role=='DISPATCHER' else '/trips'
        if live and role=='PASSENGER': path='/trips/passenger-live'
        elif not live and j%3==2: path='/notifications'
        start=time.monotonic()
        reader,writer=await asyncio.open_connection('127.0.0.1',port)
        try:
            writer.write(f'GET /api{path} HTTP/1.0\r\nHost: localhost\r\nX-Shuttle-Role: {role}\r\nCookie: {cookie}\r\nConnection: close\r\n\r\n'.encode())
            await writer.drain()
            header,body=(await reader.read()).split(b'\r\n\r\n',1)
            if header.split()[1]!=b'200': raise ValueError(header.split()[1])
            result=json.loads(body)
            if path.startswith('/trips/queue'): assert len(result['content'])==5
            elif path=='/trips': assert len(result)>0
            elif path=='/trips/passenger-live': assert result['trips'] and 'notices' in result
            return (time.monotonic()-start)*1000
        finally:
            writer.close()
            await writer.wait_closed()
    async def refresh(role,cookie,index):
        if not split:
            return await read(role,cookie,index)
        start=time.monotonic()
        await asyncio.gather(read(role,cookie,0),read(role,cookie,2))
        return (time.monotonic()-start)*1000
    samples=[]
    for j in range(rounds):
        samples.extend(await asyncio.gather(*(asyncio.wait_for(refresh(*c,j+i),20) for i,c in enumerate(clients)),return_exceptions=True))
    times=sorted(x for x in samples if isinstance(x,float))
    if len(times)!=len(samples): print('First failure',next(type(x).__name__ for x in samples if isinstance(x,Exception)))
    if not times: raise RuntimeError('No valid responses')
    unit='paired refreshes' if split else 'requests'
    print(f'{len(clients)} users, {len(samples)} {unit}, errors={len(samples)-len(times)}, median={statistics.median(times):.1f}ms p95={times[int(.95*len(times))-1]:.1f}ms',flush=True)
    return len(samples)-len(times)

def heap(pid):
    subprocess.run(['jcmd',str(pid),'GC.run'],stdout=subprocess.DEVNULL,check=True)
    report=subprocess.check_output(['jcmd',str(pid),'GC.heap_info'],text=True)
    print('After GC:',re.search(r'used [0-9]+K',report).group(),flush=True)

def run(args):
    with tempfile.TemporaryDirectory(dir='/tmp') as path:
        tmp=Path(path)
        with database(tmp,True) as (env,mysql,sql):
            port=free_port()
            env.update(PORT=str(port),BIND_ADDRESS='127.0.0.1',SEED_DEMO='true',DEMO_PASSWORD=secrets.token_hex(18),
                EMAIL_ENABLED='false',SMS_ENABLED='false',SHUTTLE_LOG=str(tmp/'app.log'),DB_POOL_MAX='8',
                DB_URL='jdbc:mysql://127.0.0.1:'+env['TEST_DB_PORT']+'/airport_shuttle_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true')
            jars=[next((WS/'target').glob('*.jar'))]
            if args.baseline: jars.insert(0,args.baseline.resolve())
            seeded=False
            for jar in jars:
                print('Testing',jar.name,flush=True)
                with process(['java','-Xmx384m','-jar',str(jar)],tmp/'app.out',env=env,cwd=WS) as proc:
                    wait_for(proc,lambda: urlopen(f'http://127.0.0.1:{port}/api/health',timeout=2).status==200)
                    if not seeded:
                        seed(sql,args.batches)
                        seeded=True
                    # Give each JVM the same authentication work and warm-up reads.
                    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
                        clients=list(pool.map(lambda i:login(port,env['DEMO_PASSWORD'],i),range(500)))
                    print('Warm-up')
                    failures=asyncio.run(burst(port,clients[:100],12))
                    print('Measured reads')
                    for repeat in range(args.repeats):
                        for n in ([100,250,500] if repeat%2==0 else [500,250,100]):
                            failures+=asyncio.run(burst(port,clients[:n],6))
                    if failures: raise RuntimeError('Comparison errors')
                    heap(proc.pid)
                    if jar==jars[-1]:
                        passengers=[c for c in clients if c[0]=='PASSENGER'][:100]
                        for split in [True,False,False,True,True,False]:
                            print('Passenger refresh', 'two requests' if split else 'combined',flush=True)
                            failures+=asyncio.run(burst(port,passengers,6,live=not split,split=split))
                        print('Dashboard workload',flush=True)
                        failures+=asyncio.run(burst(port,clients,3,True))
                        end=time.monotonic()+args.seconds
                        count=0
                        while time.monotonic()<end:
                            failures+=asyncio.run(burst(port,clients[:100],3,True))
                            count+=300
                            if count%3000==0: heap(proc.pid)
                            time.sleep(1)
                        heap(proc.pid)
                        print('Sustained requests',count,'Total failures',failures)
                        if failures: raise RuntimeError('Load errors')
if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--batches',type=int,default=100)
    parser.add_argument('--seconds',type=int,default=120)
    parser.add_argument('--repeats',type=int,choices=range(1,11),default=3)
    parser.add_argument('--baseline',type=Path)
    run(parser.parse_args())
