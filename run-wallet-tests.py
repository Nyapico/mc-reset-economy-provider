from pathlib import Path
import subprocess,os,sys,datetime
root=Path(__file__).resolve().parent
java=Path('/usr/lib/jvm/java-21-openjdk-amd64/bin')
cp=(root/'build/classpath.txt').read_text().strip()
cp=str(root/'dist/ExcellentEconomy-2.8.0-reset-money-r2.jar')+':'+cp+':/opt/minecraft/libraries/com/zaxxer/HikariCP/6.3.2/HikariCP-6.3.2.jar:/opt/minecraft/libraries/org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.jar:/opt/minecraft/libraries/com/mysql/mysql-connector-j/9.2.0/mysql-connector-j-9.2.0.jar'
cp+=':/opt/minecraft/libraries/net/md-5/bungeecord-chat/1.21-R0.2-deprecated+build.21/bungeecord-chat-1.21-R0.2-deprecated+build.21.jar:/opt/minecraft/libraries/net/kyori/adventure-text-minimessage/4.24.0/adventure-text-minimessage-4.24.0.jar'
work=root/'build'/('wallet-tests-'+datetime.datetime.now().strftime('%Y%m%d-%H%M%S'));out=work/'classes';out.mkdir(parents=True)
sources=list((root/'src/test/java').rglob('*.java'))
with (work/'compile.log').open('w') as log:subprocess.run([str(java/'javac'),'--release','21','-nowarn','-cp',cp,'-d',str(out)]+list(map(str,sources)),stdout=log,stderr=subprocess.STDOUT,check=True)
with (work/'results.log').open('w') as log:
 for url in ['jdbc:sqlite:'+str(work/'ledger.sqlite'),'jdbc:mysql://127.0.0.1:18541/mpb_fixture?allowPublicKeyRetrieval=true&useSSL=false','jdbc:mysql://127.0.0.1:18542/mpb_fixture?allowPublicKeyRetrieval=true&useSSL=false']:
  subprocess.run([str(java/'java'),'-cp',str(out)+':'+cp,'su.nightexpress.excellenteconomy.resetmoney.WalletCancellationLedgerTest',url],stdout=log,stderr=subprocess.STDOUT,check=True)
 subprocess.run([str(java/'java'),'-cp',str(out)+':'+cp,'su.nightexpress.excellenteconomy.resetmoney.RecoverableWalletServiceTest',str(work/'service')],stdout=log,stderr=subprocess.STDOUT,check=True)
print('wallet tests log '+str(work/'results.log'))
print((work/'results.log').read_text())
