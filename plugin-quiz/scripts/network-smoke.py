"""Isolated Docker network/TLS/packaged-JVM recovery exercise. Meet/StreamAPI peers are fixtures.
Does not claim full Meet/LiveKit/Manager application acceptance. No production ports are published.
"""
import argparse, base64, datetime, hashlib, hmac, json, os, pathlib, re, secrets, shutil, subprocess, tempfile, textwrap, time, uuid

parser=argparse.ArgumentParser();parser.add_argument('--deployer',required=True,type=pathlib.Path);parser.add_argument('--image',default='quiz-local-check:c7ddb93');parser.add_argument('--manager-app',action='store_true');args=parser.parse_args()
root=pathlib.Path(__file__).resolve().parents[1];deployer=args.deployer.resolve();prefix='quiz-net-'+uuid.uuid4().hex[:8]
owned=[];networks=[];stage='initialization';sensitive=[]
manager='ghcr.io/dwspurpleteam/pluginmanager:612e028c43dcb23dad85f1f470306d19565dd0b9'
jre='eclipse-temurin:25-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a'

def run(*command,input=None,env=None,check=True):
    p=subprocess.run(command,input=input,text=True,capture_output=True,env=env)
    if check and p.returncode:raise RuntimeError('Command failed in stage '+stage+' (exit '+str(p.returncode)+'): '+redact(p.stderr[-1500:]))
    return p.stdout if check else p

def redact(text):
    for value in sensitive:text=text.replace(value,'[redacted]')
    return text

def docker(*command,**kw):return run('docker',*map(str,command),**kw)
def create(name,*command):
    docker('create','--name',name,*command);owned.append(name);return name

def wait_for(test,timeout=45):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        try:
            if test():return
        except Exception:pass
        time.sleep(.2)
    raise RuntimeError('Timed out in stage '+stage)

with tempfile.TemporaryDirectory(prefix='quiz-network-smoke-') as scratch:
    scratch=pathlib.Path(scratch);tls=scratch/'tls';tls.mkdir();seed=scratch/'seed';seed.mkdir();appsecrets=scratch/'secrets';appsecrets.mkdir();client=scratch/'client';client.mkdir()
    try:
        stage='parse actual deployment configuration'
        raw=(deployer/'apps/calls/quiz/vars/base.yaml').read_text();compose=textwrap.dedent(raw.split('\ncompose:\n',1)[1])
        (scratch/'empty.env').write_text('');compose=compose.replace('./configs/service.env',json.dumps((scratch/'empty.env').as_posix()))
        env=dict(os.environ,QUIZ_SHARED_NETWORK=prefix+'-shared')
        cfg=json.loads(run('docker','compose','-f','-','config','--format','json','--no-path-resolution',input=compose,env=env))
        assert all(not service.get('ports') for service in cfg['services'].values())
        assert cfg['networks']['quiz_control']['internal'] and cfg['networks']['quiz_host']['internal']
        assert cfg['services']['quiz-control-tls']['network_mode']=='service:quiz'
        fixture=root/'backend/build/libs/quiz-network-fixture.jar';assert fixture.is_file(),'Run Gradle networkFixtureJar first'
        stage='generate temporary CA and external secrets'
        openssl=shutil.which('openssl')
        if not openssl and os.name=='nt':openssl=str(pathlib.Path(shutil.which('git')).parent.parent/'usr/bin/openssl.exe')
        run(openssl,'req','-x509','-newkey','rsa:2048','-nodes','-keyout',str(scratch/'ca.key'),'-out',str(scratch/'ca.crt'),'-days','1','-subj','/CN=Quiz network test CA')
        run(openssl,'req','-new','-newkey','rsa:2048','-nodes','-keyout',str(seed/'server.key'),'-out',str(scratch/'server.csr'),'-subj','/CN=quiz-control.vareonix.cc')
        (scratch/'san.cnf').write_text('subjectAltName=DNS:quiz-control.vareonix.cc,DNS:quiz-meet-service.vareonix.cc,DNS:quiz-streamapi.vareonix.cc,DNS:calls.vareonix.cc,DNS:postgres\n')
        run(openssl,'x509','-req','-in',str(scratch/'server.csr'),'-CA',str(scratch/'ca.crt'),'-CAkey',str(scratch/'ca.key'),'-CAcreateserial','-out',str(seed/'server.crt'),'-days','1','-extfile',str(scratch/'san.cnf'))
        for name in ['control','meet-service']:
            shutil.copyfile(seed/'server.key',tls/(name+'.key'));shutil.copyfile(seed/'server.crt',tls/(name+'.crt'))
        shutil.copyfile(scratch/'ca.crt',appsecrets/'postgres-ca.pem');shutil.copyfile(scratch/'ca.crt',client/'ca.crt')
        service=secrets.token_urlsafe(32);grant=secrets.token_urlsafe(32);activationSecret=secrets.token_urlsafe(32);admin=secrets.token_urlsafe(32);migration=secrets.token_urlsafe(32);password=secrets.token_urlsafe(32);sensitive.extend([service,grant,activationSecret,admin,migration,password])
        (seed/'admin-password').write_text(admin);(appsecrets/'meet-service-key').write_text(service);(appsecrets/'encryption-primary').write_text(base64.b64encode(secrets.token_bytes(32)).decode());(appsecrets/'spring.datasource.password').write_text(password);(appsecrets/'spring.flyway.password').write_text(migration)
        docker('run','--rm','--entrypoint','keytool','-v',str(scratch)+':/work',jre,'-importcert','-noprompt','-alias','fixture','-file','/work/ca.crt','-keystore','/work/secrets/truststore.p12','-storetype','PKCS12','-storepass','changeit')
        activation=str(uuid.uuid4());principal={'schemaVersion':2,'activationId':activation,'runtimeCallId':'RM_network','roomId':'room','subjectId':'account:network','pluginId':'quiz','session':{'id':'device-network'},'identity':{'kind':'account','identified':True},'platformRole':'moderator','platformPermissions':{'meetingJoin':True},'audience':'https://calls.vareonix.cc/apps/plugin-quiz/api/v1','scopes':['plugin.api'],'checkedAt':datetime.datetime.now(datetime.timezone.utc).isoformat(),'expiresAt':(datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(minutes=5)).isoformat()}
        def save_context():
            (seed/'context.json').write_text(json.dumps({'serviceKey':service,'activationSecret':activationSecret,'activationId':activation,'principals':{grant:principal}}))
        save_context()
        shutil.copyfile(root/'manifests/plugin-quiz-0.1.0-manifest-1.1.json',seed/'manifest.json')
        shared=prefix+'-shared';control=prefix+'-control';host=prefix+'-host'
        for name,subnet in [(shared,None),(control,'172.30.42.0/29'),(host,'172.30.43.0/29')]:
            docker('network','create',*(['--internal','--subnet',subnet] if subnet else []),name);networks.append(name)
        stage='provision isolated PostgreSQL with verify-full TLS and least-privilege roles'
        pg=create(prefix+'-pg','--network',shared,'--network-alias','postgres','-v',str(seed)+':/seed:ro','-e','POSTGRES_PASSWORD_FILE=/seed/admin-password','postgres:17.7-alpine');docker('start',pg)
        wait_for(lambda:docker('exec',pg,'pg_isready','-U','postgres',check=False).returncode==0)
        docker('exec','--user','0',pg,'sh','-c','cp /seed/server.key /var/lib/postgresql/data/server.key && cp /seed/server.crt /var/lib/postgresql/data/server.crt && chown postgres:postgres /var/lib/postgresql/data/server.* && chmod 600 /var/lib/postgresql/data/server.key')
        adminenv=dict(os.environ,PGPASSWORD=admin,QUIZ_APP_DB_PASSWORD=password,QUIZ_MIGRATION_DB_PASSWORD=migration)
        def sql(query,database='postgres'):
            return docker('exec','--env','PGPASSWORD',pg,'psql','-U','postgres','-d',database,'-At','-v','ON_ERROR_STOP=1','-c',query,env=adminenv).strip()
        sql("ALTER SYSTEM SET ssl='on'");sql('SELECT pg_reload_conf()')
        provisioning=(deployer/'apps/calls/quiz/provisioning/create-database.sql').read_text()
        docker('exec','-i','--env','PGPASSWORD','--env','QUIZ_APP_DB_PASSWORD','--env','QUIZ_MIGRATION_DB_PASSWORD',pg,'psql','-U','postgres','-v','ON_ERROR_STOP=1',env=adminenv,input=provisioning)
        stage='start real TLS Java SDK and HTTPS Meet test peers'
        peer=create(prefix+'-peer','--network',shared,'--network-alias','quiz-streamapi.vareonix.cc','--network-alias','quiz-peers','-v',str(seed)+':/seed:ro','-v',str(fixture)+':/fixture.jar:ro','--entrypoint','java',jre,'-jar','/fixture.jar','/seed/server.crt','/seed/server.key','/seed/context.json')
        docker('network','connect','--ip','172.30.43.4',host,peer);docker('start',peer)
        controlcfg=scratch/'control.conf';controlcfg.write_text((deployer/'apps/calls/quiz/configs/control-tls.conf.tmpl').read_text())
        hostcfg=scratch/'host.conf';hostcfg.write_text((deployer/'apps/calls/quiz/configs/meet-service-tls.conf.tmpl').read_text())
        def proxy(name,config,network,ip=None,alias=None):
            networkargs=['--network',network]+(['--ip',ip] if ip else [])+(['--network-alias',alias] if alias else [])
            c=create(name,*networkargs,'--read-only','--user','101:101','--cap-drop','ALL','--cap-add','NET_BIND_SERVICE','--security-opt','no-new-privileges:true','--tmpfs','/tmp','-v',str(config)+':/etc/nginx/nginx.conf:ro','-v',str(tls)+':/run/tls:ro','nginx:1.28.2-alpine');docker('start',c);return c
        hostproxy=proxy(prefix+'-host-tls',hostcfg,host,'172.30.43.2','quiz-meet-service.vareonix.cc')
        backend=prefix+'-quiz';sidecar=prefix+'-control-tls'
        def start_backend(database='plugin_quiz'):
            envfile=scratch/'backend.env';envfile.write_text('\n'.join([
                'SPRING_CONFIG_IMPORT=configtree:/run/secrets/','QUIZ_DB_URL=jdbc:postgresql://postgres:5432/'+database+'?sslmode=verify-full&sslrootcert=/run/secrets/postgres-ca.pem','QUIZ_DB_USER=quiz_app','QUIZ_MIGRATION_USER=quiz_migrator',
                'QUIZ_PUBLIC_API_BASE_URL=https://calls.vareonix.cc/apps/plugin-quiz/api/v1','QUIZ_MEET_BASE_URL=https://quiz-meet-service.vareonix.cc/meet','QUIZ_MEET_SERVICE_KEY_FILE=/run/secrets/meet-service-key','QUIZ_STREAM_API_TARGET=quiz-streamapi.vareonix.cc:443','QUIZ_ENCRYPTION_KEY_FILE=/run/secrets/encryption-primary','QUIZ_CONTROL_ENABLED=true','QUIZ_CONTROL_BIND_ADDRESS=127.0.0.1','QUIZ_CONTROL_ALLOWED_SOURCES=127.0.0.1',
                'JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError -Djavax.net.ssl.trustStore=/run/secrets/truststore.p12 -Djavax.net.ssl.trustStorePassword=changeit'])+'\n')
            create(backend,'--network',shared,'--network-alias','quiz','--env-file',str(envfile),'--read-only','--tmpfs','/tmp','-v',str(appsecrets)+':/run/secrets:ro',args.image)
            docker('network','connect','--ip','172.30.42.3','--alias','quiz-control.vareonix.cc',control,backend);docker('network','connect','--ip','172.30.43.3',host,backend);docker('start',backend)
            proxy(sidecar,controlcfg,'container:'+backend)
        start_backend()
        public=scratch/'public.conf';template=(deployer/'apps/calls/nginx/configs/nginx.conf.tmpl').read_text();block=template.split('  # Never expose scoped Meet service operations',1)[1].split('  location = /apps/plugin-attendance',1)[0]
        block='  # Never expose scoped Meet service operations'+block;block=re.sub(r'{{.*?}}','',block,flags=re.S)
        block=block.replace('/var/log/nginx/access.log quiz_safe','/dev/stdout quiz_safe')
        public.write_text("""worker_processes 1;pid /tmp/nginx.pid;events{worker_connections 256;}http{client_body_temp_path /tmp/body;proxy_temp_path /tmp/proxy;fastcgi_temp_path /tmp/fastcgi;uwsgi_temp_path /tmp/uwsgi;scgi_temp_path /tmp/scgi;log_format quiz_safe '"$request_method $uri" $status';resolver 127.0.0.11 valid=5s;upstream quiz_http{zone quiz_http 64k;server quiz:8081 resolve;}server{listen 443 ssl;ssl_certificate /run/tls/control.crt;ssl_certificate_key /run/tls/control.key;"""+block+'location /{return 404;}}}')
        publicproxy=proxy(prefix+'-public',public,shared,alias='calls.vareonix.cc')
        def curl(url,body=None,private=False,ip=None,network=None,bearer=False,expected=None):
            conf=['silent','show-error','connect-timeout = 2','max-time = 8','cacert = "/client/ca.crt"','url = "'+url+'"','write-out = "\\n%{http_code}"']
            if bearer:conf.append('header = "Authorization: Bearer '+grant+'"')
            if body is not None:(client/'body.json').write_text(json.dumps(body));conf.extend(['header = "Content-Type: application/json"','data-binary = "@/client/body.json"'])
            (client/'curl.conf').write_text('\n'.join(conf)+'\n');n=network or (control if private else shared)
            response=docker('run','--rm','--network',n,*(['--ip',ip] if ip else []),'-v',str(client)+':/client:ro','--entrypoint','curl',manager,'--config','/client/curl.conf')
            raw,code=response.rsplit('\n',1);status=int(code.strip())
            assert all(value not in raw for value in sensitive),'Sensitive response body'
            if expected is not None:assert status==expected,'Unexpected HTTP '+str(status)+' in '+stage
            return status,json.loads(raw) if raw.strip().startswith(('{','[')) else raw
        base='https://calls.vareonix.cc/apps/plugin-quiz/api/v1/activations/'+activation
        wait_for(lambda:curl('https://calls.vareonix.cc/apps/plugin-quiz/actuator/health/readiness')[0]==200)
        stage='prove private control caller ACL and public path isolation'
        command={'schemaVersion':'1.0','activationId':activation,'pluginId':'quiz','pluginVersion':'0.1.0','registryId':'test','callId':'RM_network','activationSecret':activationSecret,'initialContext':{}}
        curl('https://quiz-control.vareonix.cc/control',command,private=True,ip='172.30.42.4',expected=403)
        curl('https://calls.vareonix.cc/apps/plugin-quiz/control',command,expected=401)
        for path in ['/meet/internal-api/v1/plugin-services/activations/'+activation+'/grants/verify','/meet/INTERNAL-API/v1/PLUGIN-SERVICES/activations/'+activation+'/lifecycle','/meet//internal-api/v1/plugin-services/activations/'+activation+'/grants/verify']:
            curl('https://calls.vareonix.cc'+path,expected=404)
        if args.manager_app:
            stage='actual Manager application registry resolution and private TLS activation'
            sql('CREATE DATABASE plugin_manager')
            redis=create(prefix+'-redis','--network',shared,'--network-alias','quiz-redis','redis:7.4-alpine');docker('start',redis)
            managerKey=secrets.token_urlsafe(32);sensitive.append(managerKey)
            managerenv=scratch/'manager.env';managerenv.write_text('\n'.join([
                'DB_HOST=postgres','DB_NAME=plugin_manager','DB_USERNAME=postgres','DB_PASSWORD='+admin,'DB_MIGRATION_USERNAME=postgres','DB_MIGRATION_PASSWORD='+admin,
                'REDIS_URL=redis://quiz-redis:6379','QUARKUS_REDIS_HOSTS=redis://quiz-redis:6379','PLUGIN_MANAGER_ACTIVATION_SECRET_KEY='+managerKey,
                'PLUGIN_MANAGER_REGISTRIES_LOCAL_URL=http://quiz-peers:6080','PLUGIN_MANAGER_WORKER_POLL_INTERVAL=PT5S',
                'JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStore=/run/secrets/truststore.p12 -Djavax.net.ssl.trustStorePassword=changeit'])+'\n')
            managerApp=create(prefix+'-manager','--network',shared,'--network-alias','pluginmanager','--env-file',str(managerenv),'-v',str(appsecrets)+':/run/secrets:ro',manager)
            docker('network','connect','--ip','172.30.42.2',control,managerApp);docker('start',managerApp)
            wait_for(lambda:curl('http://pluginmanager:8080/q/openapi')[0]==200,timeout=60)
            _,registered=curl('http://pluginmanager:8080/v1/activations',{'callId':'RM_network','pluginId':'quiz','pluginVersion':'0.1.0','pluginRegistryId':'local','requestedBy':'network-test','idempotencyKey':str(uuid.uuid4())},expected=202)
            activation=registered['activationId'];principal['activationId']=activation
            activationSecret=base64.urlsafe_b64encode(hmac.new(managerKey.encode(),(activation+'\0RM_network').encode(),hashlib.sha256).digest()).decode().rstrip('=');sensitive.append(activationSecret);save_context()
            base='https://calls.vareonix.cc/apps/plugin-quiz/api/v1/activations/'+activation
            wait_for(lambda:curl('http://pluginmanager:8080/v1/activations/'+activation)[1].get('state')=='ACTIVE',timeout=60)
        else:
            curl('https://quiz-control.vareonix.cc/control',command,private=True,ip='172.30.42.2',expected=200)
        stage='exercise actual packaged REST and committed answer'
        _,created=curl(base+'/quizzes',{'requestId':str(uuid.uuid4()),'format':'import-v1','saveAs':'READY','definition':{'title':'Network recovery','questions':[{'text':'Q','multiple':False,'options':['A','B'],'correct':[0]}]}},bearer=True,expected=201)
        quiz=created['quizId'];curl(base+'/commands',{'requestId':str(uuid.uuid4()),'quizId':quiz,'type':'START','expectedControlVersion':0},bearer=True,expected=200)
        _,state=curl(base+'/state',bearer=True,expected=200);q=state['currentQuestion'];answer={'requestId':str(uuid.uuid4()),'quizId':quiz,'questionId':q['id'],'optionIds':[q['options'][0]['id']],'expectedAnswerRevision':0}
        _,ack=curl(base+'/answers',answer,bearer=True,expected=200);assert ack['answerRevision']==1
        stage='SIGKILL and recover same database credentials subscription answer and receipt'
        docker('stop',sidecar);docker('kill',backend);began=time.monotonic();docker('start',backend);docker('start',sidecar)
        wait_for(lambda:curl(base+'/state',bearer=True)[0]==200)
        _,restored=curl(base+'/state',bearer=True,expected=200);assert restored['ownAnswer']['revision']==1;_,replay=curl(base+'/answers',answer,bearer=True,expected=200);assert replay==ack
        restart_seconds=round(time.monotonic()-began,3)
        stage='backup restore into isolated database with separately provisioned keys'
        docker('exec','--env','PGPASSWORD',pg,'pg_dump','-U','postgres','-Fc','-f','/tmp/quiz.dump','plugin_quiz',env=adminenv)
        docker('stop',sidecar);docker('stop',backend);docker('rm',sidecar);owned.remove(sidecar);docker('rm',backend);owned.remove(backend)
        sql('CREATE DATABASE plugin_quiz_restore OWNER quiz_migrator');docker('exec','--env','PGPASSWORD',pg,'pg_restore','-U','postgres','-d','plugin_quiz_restore','/tmp/quiz.dump',env=adminenv)
        began=time.monotonic();start_backend('plugin_quiz_restore');wait_for(lambda:curl(base+'/state',bearer=True)[0]==200)
        _,restored=curl(base+'/state',bearer=True,expected=200);assert restored['ownAnswer']['revision']==1;_,replay=curl(base+'/answers',answer,bearer=True,expected=200);assert replay==ack
        assert sql('SELECT count(*) FROM answer','plugin_quiz_restore')=='1';assert sql("SELECT status FROM activation WHERE id='"+activation+"'",'plugin_quiz_restore')=='ACTIVE'
        restore_seconds=round(time.monotonic()-began,3)
        if args.manager_app:
            stage='actual Manager deactivation over private TLS after restore'
            curl('http://pluginmanager:8080/v1/activations/'+activation+'/deactivate',{'requestedBy':'network-test'},expected=202)
            wait_for(lambda:curl('http://pluginmanager:8080/v1/activations/'+activation)[1].get('state')=='STOPPED',timeout=60)
            assert sql("SELECT status FROM activation WHERE id='"+activation+"'",'plugin_quiz_restore')=='STOPPED'
        for name in owned:
            logs=docker('logs',name,check=False);assert all(value not in logs.stdout+logs.stderr for value in sensitive),'Secret in container logs'
        report={'result':'PASS','restartSeconds':restart_seconds,'restoreSeconds':restore_seconds,'sdk':'real1.1.0 over validated TLS','manager':'actual612e028 activate/deactivate over private TLS' if args.manager_app else 'image curl client; Manager application gate still pending','authorization':'HTTPS Meet fixture; full platform chain not tested'}
        print(json.dumps(report))
    except Exception:
        print('FAILED stage: '+stage)
        for name in owned:
            if name.endswith(('-quiz','-peer','-control-tls','-host-tls','-public','-manager')):
                logs=docker('logs','--tail','18',name,check=False);print(name+': '+redact(logs.stdout+logs.stderr))
        raise
    finally:
        for name in reversed(owned):docker('rm','-f',name,check=False)
        for name in reversed(networks):docker('network','rm',name,check=False)
