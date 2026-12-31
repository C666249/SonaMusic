from pathlib import Path
import hashlib,json,re,subprocess
root=Path(__file__).resolve().parents[1]
p=root/'app/src/main/java/dev/sona/music'
manifest=json.loads((root/'CORE_PROVENANCE.json').read_text())
for file,v in manifest['files'].items():
    assert hashlib.sha256((p/file).read_bytes()).hexdigest()==v['adapted_sha256'],file
html=(root/'app/src/main/assets/index.html').read_text()
assert 'window.sonaEvent' in html and 'setInterval(()=>{if(!playing)' not in html
assert all(x in html for x in ['shaderF','flyMap','prefers-reduced-motion','Sona.command','updateProgress'])
assert 'dev.sona.music' in (root/'app/build.gradle.kts').read_text()
print('Source provenance and interaction boundary OK:',len(manifest['files']))
