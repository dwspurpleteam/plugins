"""Isolated real-platform acceptance harness. Never connects to a production hostname.

Reuses the existing network-smoke TLS/provisioning topology. Every stateful component
is a dedicated container; cleanup is restricted to names recorded by this invocation.
No platform source or production configuration is changed. Browser assertions live in
the existing frontend test directory. --keep is for local diagnosis only.
"""
import argparse, base64, json, os, pathlib, re, secrets, shutil, ssl, subprocess, tempfile, time, urllib.error, urllib.request, uuid

from smoke_support import control_route, prepare_postgres

pins=json.loads((pathlib.Path(__file__).resolve().parents[1]/'contracts/v1/integration-pins.json').read_text(encoding='utf-8'))
p=argparse.ArgumentParser();p.add_argument('--deployer',required=True,type=pathlib.Path);p.add_argument('--meet',required=True,type=pathlib.Path);p.add_argument('--streamapi',required=True,type=pathlib.Path);p.add_argument('--meet-image',default=pins['deploymentImages']['meet']);p.add_argument('--quiz-image',default=pins['deploymentImages']['quiz']);p.add_argument('--port',default=18443,type=int);p.add_argument('--keep',action='store_true');p.add_argument('--load',action='store_true');args=p.parse_args()
root=pathlib.Path(__file__).resolve().parents[1];scratch=pathlib.Path(tempfile.mkdtemp(prefix='quiz-platform-'));prefix='quiz-platform-'+uuid.uuid4().hex[:8];owned=[];networks=[];sensitive=[];stage='initialization'
args.meet=args.meet.resolve();args.deployer=args.deployer.resolve();args.streamapi=args.streamapi.resolve()
origin='https://127.0.0.1:'+str(args.port);shared=prefix+'-shared'
jre='eclipse-temurin:25-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a'
def redact(s):
    for value in sensitive:s=s.replace(value,'[redacted]')
    return s
def run(*cmd,input=None,check=True,env=None):
    r=subprocess.run(list(map(str,cmd)),input=input,text=True,encoding='utf-8',errors='replace',capture_output=True,env=env)
    if check and r.returncode:raise RuntimeError('Command failed in '+stage+': '+redact(r.stderr[-1800:]))
    return r.stdout if check else r
def docker(*cmd,**kw):return run('docker',*cmd,**kw)
def start(alias,image,*extra,network=None,env=None):
    name=prefix+'-'+alias;net=network or shared;docker('create','--name',name,'--network',net,*([] if net.startswith('container:') else ['--network-alias',alias]),*(['--env-file',env] if env else []),*extra,image);owned.append(name);docker('start',name);return name
def envfile(name,values):
    dest=scratch/(name+'.env');dest.write_text('\n'.join(k+'='+str(v) for k,v in values.items())+'\n',encoding='utf-8');return str(dest)
def wait(test,timeout=90):
    end=time.monotonic()+timeout;last_error=None
    while time.monotonic()<end:
        try:
            value=test()
            if value:return value
        except Exception as error:last_error=error
        time.sleep(.5)
    detail='' if last_error is None else ': '+redact(str(last_error))
    raise RuntimeError('Timeout in '+stage+detail)
def phase(value):
    global stage
    stage=value;print('Stage: '+value,flush=True)
try:
    phase('shared network and temporary CA/secrets')
    docker('network', 'create', shared)
    networks.append(shared)

    tls=scratch/'tls';tls.mkdir();seed=scratch/'seed';seed.mkdir();keys=scratch/'secrets';keys.mkdir()
    openssl=shutil.which('openssl') or str(pathlib.Path(shutil.which('git')).parent.parent/'usr/bin/openssl.exe')
    (scratch/'ca.cnf').write_text('[req]\nprompt=no\ndistinguished_name=dn\nx509_extensions=v3_ca\n[dn]\nCN=Quiz isolated platform CA\n[v3_ca]\nbasicConstraints=critical,CA:TRUE\nkeyUsage=critical,keyCertSign,cRLSign\nsubjectKeyIdentifier=hash\nauthorityKeyIdentifier=keyid:always\n')
    run(openssl,'req','-x509','-newkey','rsa:2048','-nodes','-keyout',scratch/'ca.key','-out',scratch/'ca.crt','-days','1','-config',scratch/'ca.cnf')
    run(openssl,'req','-new','-newkey','rsa:2048','-nodes','-keyout',seed/'server.key','-out',scratch/'server.csr','-subj','/CN=quiz-stage.test')
    (scratch/'san.cnf').write_text('basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature,keyEncipherment\nextendedKeyUsage=serverAuth\nsubjectKeyIdentifier=hash\nauthorityKeyIdentifier=keyid,issuer\nsubjectAltName=DNS:quiz-stage.test,DNS:calls.vareonix.cc,DNS:postgres,IP:127.0.0.1\n')
    run(openssl,'x509','-req','-in',scratch/'server.csr','-CA',scratch/'ca.crt','-CAkey',scratch/'ca.key','-CAcreateserial','-out',seed/'server.crt','-days','1','-extfile',scratch/'san.cnf')
    run(openssl,'verify','-x509_strict','-purpose','sslserver','-verify_ip','127.0.0.1','-CAfile',scratch/'ca.crt',seed/'server.crt')
    shutil.copyfile(seed / 'server.key', tls / 'public.key')
    shutil.copyfile(seed / 'server.crt', tls / 'public.crt')
    admin=secrets.token_urlsafe(32);password=secrets.token_urlsafe(32);migration=secrets.token_urlsafe(32);service=secrets.token_urlsafe(32);probe=secrets.token_urlsafe(32);apiKey=secrets.token_urlsafe(32);managerKey=secrets.token_urlsafe(32);livekitSecret=secrets.token_urlsafe(32);sensitive.extend([admin,password,migration,service,probe,apiKey,managerKey,livekitSecret])
    for name,value in [('admin-password',admin),('server.crt',(seed/'server.crt').read_text()),('server.key',(seed/'server.key').read_text())]: (seed/name).write_text(value)
    for name,value in [('meet-service-key',service),('probe-service-key',probe)]: (keys/name).write_text(value)
    shutil.copyfile(scratch/'ca.crt',keys/'postgres-ca.pem')
    docker('run','--rm','--entrypoint','keytool','-v',str(scratch)+':/work',jre,'-importcert','-noprompt','-alias','stage','-file','/work/ca.crt','-keystore','/work/secrets/truststore.p12','-storetype','PKCS12','-storepass','changeit')
    phase('actual PostgreSQL, Redis, MongoDB, MinIO and NATS')
    pg=start('postgres','postgres:17.7-alpine','-v',str(seed)+':/seed:ro',env=envfile('postgres',{'POSTGRES_PASSWORD_FILE':'/seed/admin-password'}))
    # The image's temporary init server accepts Unix sockets before its final restart.
    # TCP is enabled only on the final server, so readiness cannot race that restart.
    wait(lambda:docker('exec',pg,'pg_isready','-h','127.0.0.1','-U','postgres',check=False).returncode==0)

    def sql(query,db='postgres'):
        return docker('exec','--env','PGPASSWORD',pg,'psql','-U','postgres','-d',db,'-At','-v','ON_ERROR_STOP=1','-c',query,env=dict(os.environ,PGPASSWORD=admin)).strip()
    docker('exec','--user','0',pg,'sh','-c','cp /seed/server.key /var/lib/postgresql/data/server.key && cp /seed/server.crt /var/lib/postgresql/data/server.crt && chown postgres:postgres /var/lib/postgresql/data/server.* && chmod 600 /var/lib/postgresql/data/server.key')
    sql("ALTER SYSTEM SET ssl='on'");sql('SELECT pg_reload_conf()')

    prepare_postgres(docker, pg, admin, password, migration)


    sql('CREATE DATABASE plugin_manager');sql('CREATE DATABASE plugin_registry')
    start('redis','redis:7-alpine');start('mongo','mongo:8')
    minio=start('minio','openvidu/minio:RELEASE.2026-09-22T19-25-18Z-r0',env=envfile('minio',{'MINIO_ROOT_USER':'stageadmin','MINIO_ROOT_PASSWORD':admin,'MINIO_DEFAULT_BUCKETS':'openvidu-appdata','MINIO_BROWSER':'off','MINIO_UPDATE':'off'}))
    wait(lambda:docker('exec',minio,'curl','-fsS','http://localhost:9000/minio/health/live',check=False).returncode==0)
    (scratch/'nats.conf').write_text('port:4222\nhttp:8222\nauthorization { user:streamapi,password:"'+password+'" }\njetstream {store_dir:/data,max_memory_store:8388608,max_file_store:67108864}\n')
    nats=prefix+'-nats';docker('create','--name',nats,'--network',shared,'--network-alias','nats','-v',str(scratch/'nats.conf')+':/etc/nats/nats.conf:ro','nats:2.15.1-alpine','--config','/etc/nats/nats.conf');owned.append(nats);docker('start',nats)
    phase('actual Registry and Manager')
    registry=start('registry','ghcr.io/dwspurpleteam/pluginregistry:e70178151379e010d970d21a882c207998bdad10',env=envfile('registry',{'DB_URL':'jdbc:postgresql://postgres:5432/plugin_registry','DB_USERNAME':'postgres','DB_PASSWORD':admin}))
    manager=start('pluginmanager','ghcr.io/dwspurpleteam/pluginmanager:612e028c43dcb23dad85f1f470306d19565dd0b9','-v',str(keys)+':/run/secrets:ro',env=envfile('manager',{'DB_HOST':'postgres','DB_NAME':'plugin_manager','DB_USERNAME':'postgres','DB_PASSWORD':admin,'DB_MIGRATION_USERNAME':'postgres','DB_MIGRATION_PASSWORD':admin,'REDIS_URL':'redis://redis:6379','QUARKUS_REDIS_HOSTS':'redis://redis:6379','PLUGIN_MANAGER_ACTIVATION_SECRET_KEY':managerKey,'PLUGIN_MANAGER_REGISTRIES_LOCAL_URL':'http://registry:8080','PLUGIN_MANAGER_WORKER_POLL_INTERVAL':'PT5S','JAVA_TOOL_OPTIONS':'-Djavax.net.ssl.trustStore=/run/secrets/truststore.p12 -Djavax.net.ssl.trustStorePassword=changeit'}))
    phase('actual LiveKit, StreamAPI, Meet and Quiz')
    (scratch/'livekit.yaml').write_text('port: 7880\nkeys:\n  stage: '+livekitSecret+'\nrtc:\n  node_ip: 127.0.0.1\n  use_external_ip: false\n  tcp_port: 7881\n  udp_port: 7882\nwebhook:\n  api_key: stage\n  urls:\n    - http://meet:6080/livekit/webhook\n    - http://streamapi:19080/webhooks/livekit\n')
    livekit=prefix+'-openvidu';docker('create','--name',livekit,'--network',shared,'--network-alias','openvidu','-p','127.0.0.1:7881:7881','-p','127.0.0.1:7882:7882/udp','-v',str(scratch/'livekit.yaml')+':/config.yaml:ro','ghcr.io/dwspurpleteam/openvidu:f08b8d3a05826af75d5ce2182127d41b62a0baaa','--config','/config.yaml');owned.append(livekit);docker('start',livekit)
    raw=(args.streamapi/'configs/local.yaml').read_text().replace('127.0.0.1:9000','pluginmanager:9000').replace('127.0.0.1:19090','0.0.0.0:19090').replace('127.0.0.1:19080','0.0.0.0:19080').replace('ws://127.0.0.1:17880','ws://openvidu:7880').replace('api_key: streamapi-dev','api_key: stage').replace('streamapi-development-secret-00000000',livekitSecret).replace('nats://127.0.0.1:14222','nats://nats:4222').replace('password: streamapi-dev','password: '+password)
    (scratch/'streamapi.yaml').write_text(raw)
    stream=prefix+'-streamapi';docker('create','--name',stream,'--network',shared,'--network-alias','streamapi','-v',str(scratch/'streamapi.yaml')+':/config.yaml:ro','ghcr.io/dwspurpleteam/streamapi:06fae98daa073fc72dc5202d8d37ba08036f7aaa','-config','/config.yaml');owned.append(stream);docker('start',stream)

    integrations = {
        'schemaVersion': 1,
        'plugins': [
            {
                'pluginId': plugin,
                'serviceKeyFile': '/run/secrets/' + key,
                'allowedSources': ['docker:quiz'],
                'scopes': scopes,
            }
            for plugin, key, scopes in [
                ('quiz', 'meet-service-key', ['grant.verify', 'call.roster.read', 'call.lifecycle.read']),
                ('probe', 'probe-service-key', ['grant.verify']),
            ]
        ],
    }
    (scratch/'integration.json').write_text(json.dumps(integrations))

    meet=start('meet',args.meet_image,'-v',str(keys)+':/run/secrets:ro','-v',str(scratch/'integration.json')+':/run/plugin-integration.json:ro',env=envfile('meet',{'SERVER_PORT':6080,'MEET_BASE_PATH':'/meet','MEET_BASE_URL':origin,'MEET_INITIAL_ADMIN_USER':'stageadmin','MEET_INITIAL_ADMIN_PASSWORD':admin,'MEET_INITIAL_API_KEY':apiKey,'MEET_MONGO_URI':'mongodb://mongo:27017','MEET_MONGO_DB_NAME':'quiz-platform','MEET_REDIS_HOST':'redis','MEET_REDIS_PASSWORD':'','MEET_PLUGIN_MANAGER_URL':'http://pluginmanager:8080','MEET_PLUGIN_INTEGRATION_CONFIG_FILE':'/run/plugin-integration.json','MEET_PLUGIN_ACTIVATION_MOCK':'false','LIVEKIT_URL':origin.replace('https:','wss:')+'/livekit','LIVEKIT_URL_PRIVATE':'ws://openvidu:7880','LIVEKIT_API_KEY':'stage','LIVEKIT_API_SECRET':livekitSecret,'MEET_S3_SERVICE_ENDPOINT':'http://minio:9000','MEET_S3_ACCESS_KEY':'stageadmin','MEET_S3_SECRET_KEY':admin,'MEET_S3_BUCKET':'openvidu-appdata','MEET_AWS_REGION':'us-east-1','MEET_S3_WITH_PATH_STYLE_ACCESS':'true','MEET_INITIAL_WEBHOOK_ENABLED':'false','MEET_CAPTIONS_ENABLED':'false'}))

    quiz=start('quiz',args.quiz_image,'--memory','1g','-v',str(keys)+':/run/secrets:ro',env=envfile('quiz',{'QUIZ_DB_PASSWORD':password,'QUIZ_MIGRATION_PASSWORD':migration,'QUIZ_DB_URL':'jdbc:postgresql://postgres:5432/plugin_quiz?sslmode=verify-full&sslrootcert=/run/secrets/postgres-ca.pem','QUIZ_DB_USER':'quiz_app','QUIZ_MIGRATION_USER':'quiz_migrator','QUIZ_PUBLIC_API_BASE_URL':origin+'/apps/plugin-quiz/api/v1','QUIZ_MEET_BASE_URL':'http://meet:6080/meet','QUIZ_MEET_SERVICE_KEY':service,'QUIZ_STREAM_API_TARGET':'quiz-stage.test:443','QUIZ_ENCRYPTION_KEY':base64.b64encode(secrets.token_bytes(32)).decode(),'QUIZ_CONTROL_ENABLED':'true','QUIZ_CONTROL_BIND_ADDRESS':'quiz','QUIZ_CONTROL_INGRESS':'ingress','QUIZ_CONTROL_MANAGER':'pluginmanager','JAVA_TOOL_OPTIONS':'-XX:MaxRAMPercentage=70 -Djavax.net.ssl.trustStore=/run/secrets/truststore.p12 -Djavax.net.ssl.trustStorePassword=changeit'}))

    phase('public TLS proxy, frontend and real dependency readiness')
    client=args.meet/'node_modules/livekit-client/dist/livekit-client.umd.js'
    if not client.is_file():raise RuntimeError('Install existing Meet frontend dependencies to supply livekit-client UMD JavaScript')
    print('LiveKit test asset: '+client.name,flush=True) # Never select the neighboring .js.map.
    proxyconf=scratch/'public.conf';proxyconf.write_text('''events{worker_connections 2048;}http{include /etc/nginx/mime.types;log_format safe '$request_method $uri $status $request_time';access_log /dev/stdout safe;server{listen 443 ssl;http2 on;ssl_certificate /run/tls/public.crt;ssl_certificate_key /run/tls/public.key;location ^~ /meet/internal-api/v1/plugin-services/{return 404;}location /meet/{proxy_pass http://meet:6080;proxy_set_header Host $http_host;}location /apps/plugin-quiz/{proxy_pass http://quiz:8081/;proxy_buffering off;proxy_read_timeout 600s;}location /livekit/{proxy_pass http://openvidu:7880/;proxy_http_version 1.1;proxy_set_header Upgrade $http_upgrade;proxy_set_header Connection "upgrade";}location = /test-livekit.js{alias /test/livekit.js;}location = /test.html{root /test;}location /v1/plugins{proxy_pass http://registry:8080;}location /streamapi.v1.{grpc_pass grpc://streamapi:19090;grpc_read_timeout 24h;grpc_send_timeout 24h;}location /{return 404;}}}''')
    (scratch/'test.html').write_text(r'''<html><head><script src="/test-livekit.js"></script></head><body>Isolated platform client<script>
const activationId=new URL(location.href).searchParams.get('activationId');
if(activationId){const c=new MessageChannel();c.port1.onmessage=e=>{if(e.data.type==='PluginGetLaunchParamsResult')parent.postMessage({type:'TestAttackerGrant'},location.origin);};const random=()=>btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32)))).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,'');parent.postMessage({type:'PluginGetLaunchParams',schemaVersion:2,requestId:random(),nonce:random(),activationId},location.origin,[c.port2]);}
</script></body></html>''')
    proxyconf.write_text(proxyconf.read_text().replace(
        'http2 on;', 'http2 on; resolver 127.0.0.11 valid=5s ipv6=off; ' + control_route(args.deployer)
    ))
    public=start('quiz-stage.test','nginx:1.28.2-alpine','--network-alias','ingress','--network-alias','calls.vareonix.cc','-p','127.0.0.1:'+str(args.port)+':443','-v',str(proxyconf)+':/etc/nginx/nginx.conf:ro','-v',str(tls)+':/run/tls:ro','-v',str(client)+':/test/livekit.js:ro','-v',str(scratch/'test.html')+':/test/test.html:ro')
    ctx=ssl.create_default_context(cafile=str(scratch/'ca.crt'))
    ctx.verify_flags|=ssl.VERIFY_X509_STRICT
    local_http=urllib.request.build_opener(urllib.request.ProxyHandler({}),urllib.request.HTTPSHandler(context=ctx))
    def request(path,body=None,headers=None):
        req=urllib.request.Request(origin+path,data=json.dumps(body).encode() if body is not None else None,headers={'Content-Type':'application/json',**(headers or {})})
        try:
            with local_http.open(req,timeout=5) as res:return res.status,json.loads(res.read() or 'null')
        except urllib.error.HTTPError as error:return error.code,error.read().decode()[:1500]
    wait(lambda:request('/meet/api/v1/rooms',headers={'x-api-key':apiKey})[0]==200,timeout=120)
    wait(lambda:request('/apps/plugin-quiz/actuator/health/readiness')[0]==200)
    # Direct navigation sends the public origin. Meet's sandbox sends the opaque origin.
    base = origin + '/apps/plugin-quiz/'
    with local_http.open(base, timeout=5) as page:
        assets = re.findall(r'(?:href|src)="[.]/assets/([A-Za-z0-9_.-]+[.](?:js|css))"', page.read().decode())
    assert {name.split('.')[-1] for name in assets} == {'css', 'js'}
    for name in assets:
        for source in (origin, 'null'):
            req = urllib.request.Request(base + 'assets/' + name, headers={'Origin': source})
            with local_http.open(req, timeout=5) as res:
                assert res.status == 200 and res.read()
                expected = ('text/css',) if name.endswith('.css') else ('text/javascript', 'application/javascript')
                assert res.headers.get_content_type() in expected

    assert request('/apps/plugin-quiz/assets/' + assets[0], headers={'Origin': 'https://other.invalid'})[0] == 403
    api_path = '/apps/plugin-quiz/api/v1/activations/' + str(uuid.uuid4()) + '/state'
    assert request(api_path, headers={'Origin': origin})[0] == 403

    # Internal HTTP clients run inside the owned network; no service port is publicly mapped.
    status, _ = request('/apps/plugin-quiz/control', {}, headers={'X-Control-Source': 'pluginmanager'})
    assert status == 403, 'Public control request was not rejected'

    def internal(url,body=None):
        script='const r=await fetch('+json.dumps(url)+','+json.dumps({'method':'POST','headers':{'content-type':'application/json'},'body':json.dumps(body)} if body is not None else {})+');console.log(JSON.stringify({status:r.status,body:await r.text()}));'
        return json.loads(docker('exec',meet,'node','--input-type=module','-e',script))
    direct = internal('http://quiz:8082/control', {})
    assert direct['status'] == 403, 'Direct control request from Meet was not rejected'

    wait(lambda:internal('http://registry:8080/health')['status']==200)
    phase('register actual Quiz manifest and provision two identified members')
    manifest=json.loads((root/'manifests/plugin-quiz-1.0.0-manifest-1.1.json').read_text())
    result=internal('http://registry:8080/v1/plugins',{'id':'quiz','name':manifest['name'],'description':manifest['description']});assert result['status']==201,result
    manifest['frontend']['url-web']=origin+'/apps/plugin-quiz/'
    manifest['backend']['health-url']='https://quiz-stage.test/apps/plugin-quiz/actuator/health'
    result=internal('http://registry:8080/v1/plugins/quiz/versions',manifest);assert result['status']==201,result
    status,room=request('/meet/api/v1/rooms',{'roomName':'Isolated Quiz platform'},headers={'x-api-key':apiKey});assert status==201,(status,room)
    users=[]
    for name,role in [('Moderator','moderator'),('Speaker','speaker')]:
        status,member=request('/meet/api/v1/rooms/'+room['roomId']+'/members',{'name':name,'baseRole':role},headers={'x-api-key':apiKey});assert status==201,(status,member)
        status,token=request('/meet/internal-api/v1/rooms/'+room['roomId']+'/members/token',{'secret':member['memberId'],'joinMeeting':True,'participantName':name});assert status==200,(status,token)
        users.append({'name':name,'memberId':member['memberId'],'token':token['token']})
    settings={'origin':origin,'roomId':room['roomId'],'users':users,'caFile':str(scratch/'ca.crt'),'meetContainer':meet,'managerContainer':manager,'quizContainer':quiz,'prefix':prefix,'apiKey':apiKey}
    settingsfile=scratch/'browser.json';settingsfile.write_text(json.dumps(settings));sensitive.extend(x['token'] for x in users)
    phase('real LiveKit membership, Meet activation/grants and Quiz browser assertions')
    result=run('node',root/'frontend/test/platform-integration.mjs',settingsfile);print(redact(result),flush=True)
    phase('minimal second client, actual host selection and service isolation')
    result=run('node',root/'frontend/test/platform-extensibility.mjs',settingsfile);print(redact(result),flush=True)
    if args.load:
        phase('AC020 real single-call30 gate')
        result=run('node',root/'frontend/test/platform-load.mjs',settingsfile);print(redact(result),flush=True)
    for name in owned:
        logs=docker('logs',name,check=False);assert all(value not in logs.stdout+logs.stderr for value in sensitive),'Credential found in '+name+' logs'
    print(json.dumps({'result':'PASS','topology':'real Meet/Manager/Registry/Redis/Mongo/LiveKit/StreamAPI/Quiz/PostgreSQL/MinIO/NATS','meetImage':args.meet_image,'quizImage':args.quiz_image}),flush=True)
except Exception:
    print('FAILED stage: '+stage,flush=True)
    for name in owned:
        if name.endswith(('-mongo','-redis','-postgres','-minio','-nats')):continue
        logs=docker('logs','--tail','8',name,check=False);print(name+': '+redact(logs.stdout+logs.stderr),flush=True)
    raise
finally:
    if args.keep:print('Owned isolated resources retained for diagnosis: '+prefix+'; scratch: '+str(scratch),flush=True)
    else:
        for name in reversed(owned):docker('rm','-f',name,check=False)
        for name in reversed(networks):docker('network','rm',name,check=False)
        resolved=scratch.resolve()
        if resolved.parent!=pathlib.Path(tempfile.gettempdir()).resolve() or not resolved.name.startswith('quiz-platform-'):
            raise RuntimeError('Refusing cleanup outside the owned temporary directory')
        shutil.rmtree(resolved)
