from pathlib import Path
import json,hashlib,subprocess,os,zipfile,shutil
root=Path(__file__).resolve().parent
pins=json.loads((root/'dependency-lock.json').read_text());files=[]
for pin in pins:
 p=Path(pin['path']);alternate=root/'libs'/p.name
 if alternate.exists():p=alternate
 if not p.exists() or hashlib.sha256(p.read_bytes()).hexdigest()!=pin['sha256']:raise RuntimeError('Missing or changed compile dependency '+p.name)
 files.append(p)
cp=':'.join(map(str,files));out=root/'build/classes';shutil.rmtree(out,ignore_errors=True);out.mkdir(parents=True,exist_ok=True)
overrides={p.relative_to(root/'src/main/java') for p in (root/'src/main/java').rglob('*.java')}
sources=[p for p in (root/'vendor/src/main/java').rglob('*.java') if p.relative_to(root/'vendor/src/main/java') not in overrides]+list((root/'src/main/java').rglob('*.java'))
java=Path(os.environ.get('JAVA_HOME','/usr/lib/jvm/java-21-openjdk-amd64'))/'bin'
subprocess.run([str(java/'javac'),'--release','21','-encoding','UTF-8','-Xlint:-removal','-nowarn','-cp',cp,'-d',str(out)]+list(map(str,sources)),check=True)
dist=root/'dist';dist.mkdir(exist_ok=True);jar=dist/'ExcellentEconomy-2.8.0-reset-money-r2.jar'
with zipfile.ZipFile(jar,'w',compression=zipfile.ZIP_DEFLATED) as z:
 for p in sorted(out.rglob('*.class')):
  info=zipfile.ZipInfo(p.relative_to(out).as_posix(),(2026,4,22,0,0,0));info.compress_type=zipfile.ZIP_DEFLATED;z.writestr(info,p.read_bytes())
 for p in sorted((root/'vendor/src/main/resources').rglob('*')):
  if p.is_file():
   data=p.read_bytes().replace(b'${version}',b'2.8.0-reset-money-r2');info=zipfile.ZipInfo(p.relative_to(root/'vendor/src/main/resources').as_posix(),(2026,4,22,0,0,0));info.compress_type=zipfile.ZIP_DEFLATED;z.writestr(info,data)
 for filename in ['LICENSE','upstream-pin.json']:
  p=root/'vendor'/filename if filename=='LICENSE' else root/filename
  if p.exists():z.writestr(zipfile.ZipInfo('META-INF/'+filename,(2026,4,22,0,0,0)),p.read_bytes())
(root/'build/classpath.txt').write_text(cp)
print('full source compile PASS sources='+str(len(sources)))
print('JAR SHA256 '+hashlib.sha256(jar.read_bytes()).hexdigest())
