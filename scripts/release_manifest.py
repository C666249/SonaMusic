import hashlib,json,os,re,pathlib
out=pathlib.Path('stable-out')
bad=(out/'badging.txt').read_text()
name,code,version=re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",bad).groups()
assert name=='dev.sona.music' and re.fullmatch(r'\d+\.\d+\.\d+',version)
signer=os.environ['SIGNER_SHA256']
assert re.search(r'Signer #1 certificate SHA-256 digest:\s*'+signer,(out/'signer.txt').read_text(),re.I)
apk=out/f'SONA-{code}.apk'
(out/'signed.apk').rename(apk)
notes=(pathlib.Path('RELEASE_NOTES.md').read_text().split('## 本次更新',1)[1]).strip()[:1000]
assert notes
manifest=dict(packageName=name,versionCode=int(code),versionName=version,channel='stable',sourceBranch='main',sourceCommit=os.environ['GITHUB_SHA'],certificateSha256=signer,sha256=hashlib.sha256(apk.read_bytes()).hexdigest(),sizeBytes=apk.stat().st_size,releaseNotes=notes,apkUrl=f'https://github.com/C666249/SonaMusic/releases/download/sona-stable-{code}/{apk.name}')
(out/'stable-update.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2))
