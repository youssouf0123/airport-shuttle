"""One-time local bootstrap for an operator explicitly nominated by the owner."""
from operations import CONFIG, os, re, sp, urlparse
import sys

def bootstrap(config,email):
    url=urlparse(config.get('DB_URL','jdbc:mysql://127.0.0.1:3306/airport_shuttle').removeprefix('jdbc:'))
    name=url.path.lstrip('/')
    if url.scheme!='mysql' or url.hostname not in ('localhost','127.0.0.1') or not re.fullmatch('[a-zA-Z0-9_]+',name):
        raise ValueError('Only a local database can bootstrap an administrator')
    if not email or '@' not in email or email.lower().endswith('@shuttle.local'):
        raise ValueError('Choose a real dispatcher account')
    query=f"""
        START TRANSACTION;
        SELECT id FROM users WHERE role='DISPATCHER' ORDER BY id FOR UPDATE;
        SET @existing=(SELECT COUNT(*) FROM users WHERE role='DISPATCHER' AND active=1 AND dispatch_access='ADMINISTRATOR');
        SET @candidate=(SELECT id FROM users WHERE role='DISPATCHER' AND active=1
          AND CAST(LOWER(email) AS BINARY)=UNHEX('{email.strip().lower().encode().hex()}'));
        UPDATE users SET dispatch_access='ADMINISTRATOR' WHERE id=@candidate AND @existing=0;
        SET @changed=ROW_COUNT();
        INSERT INTO operation_audit(actor_id,actor_role,action,target,result)
          SELECT @candidate,'LOCAL_OPERATOR','Initial administrator grant',CONCAT('account ',@candidate),200 WHERE @changed=1;
        COMMIT;
        SELECT @changed;
    """
    result=sp.check_output(['mysql','--no-defaults','-h127.0.0.1','-P'+str(url.port or 3306),
                  '-u'+config.get('DB_USER','airport_shuttle'),'-BN',name],
                  input=query,text=True,env=dict(os.environ,MYSQL_PWD=config['DB_PASSWORD']))
    if result.strip().splitlines()[-1]!='1':
        raise SystemExit('No changes. Check the account and whether an administrator already exists.')
    print('First administrator assigned. Reload Dispatcher.')

if __name__=='__main__':
    if len(sys.argv)!=2: raise SystemExit('Provide exactly one dispatcher email.')
    bootstrap(CONFIG,sys.argv[1])
