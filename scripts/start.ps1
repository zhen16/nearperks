param([int]$Port=18081,[ValidateSet('local','redis','db')]$Mode='local',[switch]$Build)
$ErrorActionPreference='Stop'
Set-Location "$PSScriptRoot/.."
if(!$env:LAB_PASSWORD){throw 'Set LAB_PASSWORD for this isolated lab first. Reuse the same value on restart.'}
if(!$env:JAVA_HOME){throw 'Set JAVA_HOME to JDK 8'}
$env:DB_PASSWORD=$env:LAB_PASSWORD
$env:DB_URL='jdbc:mysql://127.0.0.1:13306/nearperks?allowPublicKeyRetrieval=true&useSSL=false&characterEncoding=utf8&serverTimezone=Asia/Shanghai'
$env:REDIS_PORT='16379'
$env:SPRING_PROFILES_ACTIVE='demo'
$env:NEARPERKS_ADMINKEY=$env:NP_ADMIN_KEY
$env:NEARPERKS_ADMIN_KEY=$env:NP_ADMIN_KEY
$jar='target/nearperks-server-0.0.1-SNAPSHOT.jar'
if($Build -or !(Test-Path $jar)){
    mvn -B package
    if($LASTEXITCODE){throw 'Maven package failed'}
}
docker compose up -d --no-recreate
if($LASTEXITCODE){throw 'Docker compose failed'}
for($i=0;$i -lt 60;$i++){
    $stock=docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -h127.0.0.1 -u nearperks -N nearperks -e "select stock from tb_seckill_voucher where voucher_id=101"' 2>$null
    if($LASTEXITCODE -eq 0 -and "$stock" -match '^\d+$'){break}
    Start-Sleep 2
}
if($i -eq 60){throw 'Sample voucher or MySQL unavailable'}
$exists=docker compose exec -T redis redis-cli EXISTS np:seckill:stock:101
if("$exists" -eq "0"){
    if("$stock" -ne '100'){throw 'Missing live stock. Reconcile previous reservations before restarting.'}
    docker compose exec -T redis redis-cli SET np:seckill:stock:101 100 NX
}
& "$env:JAVA_HOME/bin/java.exe" -Xmx300m -jar $jar --server.address=127.0.0.1 "--server.port=$Port" "--nearperks.cache.mode=$Mode"
