"""Emulator smoke/interaction tests with an original silent PCM fixture, never external music."""
import json,subprocess,time,urllib.request,websocket,wave,struct,re,pathlib,xml.etree.ElementTree as ET
root=pathlib.Path('results');root.mkdir(exist_ok=True)
def adb(*args):return subprocess.check_output(['adb',*args],stderr=subprocess.STDOUT).decode('utf-8','replace')
def check_retry(fn,reason,timeout=35):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        try:
            r=fn()
            if r:return r
        except Exception:pass
        time.sleep(.5)
    raise AssertionError(reason)
def screenshot(name):
    with (root/(name+'.png')).open('wb') as f:subprocess.run(['adb','exec-out','screencap','-p'],stdout=f,check=True)
def connect():
    pid=check_retry(lambda:adb('shell','pidof','dev.sona.music').strip(),'process did not start')
    adb('forward','tcp:9222','localabstract:webview_devtools_remote_'+pid.split()[0])
    tabs=check_retry(lambda:json.load(urllib.request.urlopen('http://127.0.0.1:9222/json',timeout=3)),'debug WebView missing')
    tab=next(t for t in tabs if 'sona.local' in t.get('url',''))
    return websocket.create_connection(tab['webSocketDebuggerUrl'],timeout=10,suppress_origin=True)
class CDP:
    def __init__(self,s):self.s=s;self.id=0
    def call(self,m,p=None):
        self.id+=1; self.s.send(json.dumps(dict(id=self.id,method=m,params=p or {})))
        while True:
            x=json.loads(self.s.recv())
            if x.get('id')==self.id:
                if 'error'in x:raise RuntimeError(x['error'])
                return x.get('result',{})
    def js(self,j):return self.call('Runtime.evaluate',{'expression':j,'returnByValue':True})['result'].get('value')
    def tap(self,sel):
        xy=self.js(f'(()=>{{const e=document.querySelector({json.dumps(sel)});if(!e) return null; e.scrollIntoView({{block:"nearest"}});const b=e.getBoundingClientRect();return [b.x+b.width/2,b.y+b.height/2]}})()')
        assert xy
        self.call('Input.dispatchTouchEvent',{'type':'touchStart','touchPoints':[dict(x=xy[0],y=xy[1])]})
        self.call('Input.dispatchTouchEvent',{'type':'touchEnd','touchPoints':[]})
def visible_texts():
    adb('shell','uiautomator','dump','/sdcard/sona-window.xml')
    return ET.fromstring(adb('shell','cat','/sdcard/sona-window.xml'))
def choose_node(texts, exact=False, hold=False, resource=False, tree=None):
    if tree is None:tree=visible_texts()
    for n in tree.iter('node'):
        if resource and any(t in n.attrib.get('resource-id','') for t in texts) or not resource and any((t.lower() in [n.attrib.get('text','').strip().lower(), n.attrib.get('content-desc','').strip().lower()]) if exact else (t.lower() in (n.attrib.get('text','')+' '+n.attrib.get('content-desc','')).lower()) for t in texts):
            x=list(map(int,re.findall(r'\d+',n.attrib['bounds'])))
            if len(x)==4:
                xx=str((x[0]+x[2])//2); yy=str((x[1]+x[3])//2)
                if hold:adb('shell','input','swipe',xx,yy,xx,yy,'850')
                else:adb('shell','input','tap',xx,yy)
                return True
    return False
try:
    with wave.open('/tmp/sona_test.wav','wb') as w:
        w.setnchannels(1);w.setsampwidth(2);w.setframerate(16000);w.writeframes(b'\x00\x00'*(16000*25))
    time.sleep(25) # Let the freshly booted Android system and DocumentsUI settle.
    adb('push','/tmp/sona_test.wav','/sdcard/Download/sona_test.wav')
    adb('shell','am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/Download/sona_test.wav')
    adb('shell','am','start','-n','dev.sona.music/.MainActivity')
    c=CDP(connect())
    check_retry(lambda:c.js('typeof window.sonaEvent==="function"'),'web surface not initialized')
    check_retry(lambda:c.js('document.readyState==="complete" && !!ambient.dataset.palette && ["webgl","canvas2d","css"].includes(ambient.dataset.renderer)'), 'ambient renderer/palette not initialized',25)
    time.sleep(1.5)
    screenshot('01-home')
    assert c.js('document.documentElement.scrollWidth<=innerWidth+1')
    c.tap('#featurePlay')
    def choose_fixture():
        tree=visible_texts()
        nodes=list(tree.iter('node'))
        if any("isn't responding" in n.attrib.get('text','') and n.attrib.get('package')=='android' for n in nodes):
            print('Emulator system ANR encountered; waiting for genuine picker')
            if choose_node(['Wait'],exact=True,tree=tree):time.sleep(8)
            return False
        if not any('documentsui' in n.attrib.get('package','').lower() for n in nodes):return False
        if choose_node(['sona_test.wav','sona_test'],exact=True,hold=True,tree=tree):return True
        if choose_node(['Downloads','下载'],exact=True,tree=tree):time.sleep(1);return False
        if choose_node(['Show roots','Open navigation drawer','显示根目录'],tree=tree):time.sleep(1)
        return False
    check_retry(choose_fixture,'fixture not selectable in real Android picker',100)
    # Multiple-selection DocumentsUI may require a separate Open/Select confirmation.
    time.sleep(1)
    screenshot('01b-picker-after-select')
    print('after selection:', adb('shell','dumpsys','activity','activities').split('topResumedActivity=')[-1].splitlines()[0][:400])
    tree=visible_texts()
    (root/'picker.xml').write_text(ET.tostring(tree,encoding='unicode'))
    if any('documentsui' in n.attrib.get('package','').lower() for n in tree.iter('node')):
        # A long-press selects rather than launching the system audio preview.
        check_retry(lambda:choose_node(['Open','Select','Choose','打开','选择','确定'],exact=True) or choose_node(['action_menu_open','action_menu_select'],resource=True),'picker confirmation missing',15)
    check_retry(lambda:c.js('document.querySelectorAll("#homeList .row").length>0'),'import did not finish',35)
    screenshot('02-library-import')
    c.tap('#homeList .row')
    check_retry(lambda:c.js('document.getElementById("player").classList.contains("open")'),'player detail failed')
    check_retry(lambda:c.js('state.playing && state.pos>0'),'actual playback has not advanced',30)
    screen=c.js('({id:activeTrack.id,playing:state.playing,pos:state.pos,palette:ambient.dataset.palette})')
    assert screen['playing'] and screen['pos']>0
    print('Real local playback:',screen)
    assert c.js('getComputedStyle(document.querySelector("#play svg")).fill === "rgb(255, 255, 255)"'), 'pause glyph must remain white'
    screenshot('03-playing')
    # Real Android WebView frame sampling: exact visual SVG start, single group owner,
    # live geometry retarget and simultaneous terminal handoff (synthetic UI-only perturbation).
    c.tap('#back')
    check_retry(lambda:c.js('flyMap.size===0 && !playerOpen'),'initial hero close failed',3)
    c.js('''(()=>{window.heroTestFrames=[];window.heroTestStop=false;window.heroTestStart=null;window.heroTestEnd=null;
      const inspect=()=>[...flyMap].map(([key,r])=>({key,pose:{...r.pose},rect:(()=>{const b=r.node.getBoundingClientRect();return {x:b.x,y:b.y,w:b.width,h:b.height}})(),to:{...r.to},hidden:r.dest.classList.contains('hero-suppressed'),tag:r.layers[0].node.tagName}));
      function take(){heroTestFrames.push(inspect());if(!heroTestStop)requestAnimationFrame(take)}requestAnimationFrame(take);
      const originalStop=stopHero;window.heroTestRestore=()=>{stopHero=originalStop};
      stopHero=function(flush=true){if(flush&&flyMap.size===4)window.heroTestEnd=inspect();return originalStop(flush)};
      document.getElementById('miniOpen').addEventListener('click',()=>{
        const icon=flyMap.get('play');if(icon)window.heroTestStart={icon:icon.layers[0].node.tagName,width:icon.from.w,targets:inspect()};
        // Schedule the mid-flight change inside WebView, not across slow CDP round trips.
        setTimeout(()=>{if(flyMap.size===4)document.querySelector('.player-main').style.paddingLeft='42px'},130)
      },{once:true});
    })()''')
    start_width=c.js('document.querySelector("#miniPlay svg").getBoundingClientRect().width')
    c.tap('#miniOpen')
    check_retry(lambda:c.js('flyMap.size===0 && playerOpen'),'hero retarget not finished',5)
    evidence=c.js('(()=>{heroTestStop=true;heroTestRestore();return {start:heroTestStart,end:heroTestEnd,frames:heroTestFrames.filter(a=>a.length)}})()')
    start=evidence['start'];frames=evidence['frames'];end=evidence['end']
    assert start and start['icon'].lower()=='svg' and abs(start['width']-start_width)<1,(start,start_width)
    assert len(frames)>=5, ('not enough Android frame samples',len(frames))
    assert end and len(end)==4,'missing final painted handoff snapshot'
    assert all(len(a)==4 and all(e['hidden'] for e in a) for a in frames+[end]),'early handoff or missing shared element'
    assert all(max(abs(e['pose'][k]-e['rect'][k]) for k in ('x','y','w','h'))<1 for a in frames+[end] for e in a),'rendered overlay bounds drift'
    initial=next(e for e in start['targets'] if e['key']=='title')['to']
    assert any(abs(next(e for e in a if e['key']=='title')['to']['x']-initial['x'])>2 for a in frames), 'mid-flight geometry change never occurred'
    for e in end:
        assert max(abs(e['pose'][k]-e['to'][k]) for k in ['x','y','w','h','font'])<1,(e['key'],e['pose'],e['to'])
    for e in frames[-1]:
        assert max(abs(e['pose'][k]-e['to'][k]) for k in ['x','y','w','h','font'])<4,(e['key'],e['pose'],e['to'])
    print('PASS: Android shared-element frame ownership, SVG bounds, live retarget, terminal poses',len(frames))
    c.js("document.querySelector('.player-main').style.paddingLeft=''")
    c.tap('#back');time.sleep(.12);c.tap('#miniOpen');time.sleep(.12);c.tap('#back')
    check_retry(lambda:c.js('flyMap.size===0 && document.querySelectorAll(".hero-suppressed,.hero-fly,.hero-aux").length===0 && !playerOpen'),'hero has not settled after rapid reversal',2)
    print('Hero cleanup:',c.js('({clones:flyMap.size,hidden:document.querySelectorAll(".hero-suppressed").length,open:playerOpen})'))
    c.tap('#miniOpen');time.sleep(.65);c.tap('#like');check_retry(lambda:c.js('state.favorites.some(t=>t.id===activeTrack.id)'),'native favorite failed',10)
    c.tap('#play');check_retry(lambda:c.js('!state.playing'),'pause failed')
    assert c.js('getComputedStyle(document.querySelector("#play svg")).fill === "rgb(255, 255, 255)"'), 'play glyph must remain white'
    screenshot('04-paused')
    adb('shell','input','keyevent','4');time.sleep(.7)
    assert c.js('!playerOpen')
    # Confirm an explicit authorized link reaches Media3 via real TLS, not a provider or catalog.
    c.tap('#nav button[data-mode="search"]')
    c.tap('#searchInput')
    c.call('Input.insertText',{'text':'https://localhost:18843/sona_test.wav'})
    c.tap('#submitSearch')
    check_retry(lambda:c.js('!document.getElementById("directPlay").hidden'),'direct-link confirmation not shown',10)
    c.tap('#directPlay')
    check_retry(lambda:c.js('playerOpen && activeTrack.source==="direct" && state.playing && state.pos>0'),'authorized TLS audio not advancing',35)
    assert c.js('!activeTrack.sourceId && !activeTrack.variants'),'raw direct URL leaked to WebView'
    screenshot('05-authorized-https')
    print('PASS: authorized self-generated HTTPS audio advanced through Media3')
    # Actual persistent source manager interaction, separate authorized test URL.
    c.tap('#back');check_retry(lambda:c.js('!playerOpen && flyMap.size===0'),'close direct player failed')
    c.tap('#nav button[data-mode="library"]')
    c.tap('#sourceAdd')
    check_retry(lambda:c.js('document.getElementById("sourceForm").classList.contains("open")'),'source form failed')
    # The source form hides the fixed mini-player dock while editing. Centre
    # controls in the visible viewport and verify real hit-testing before tapping.
    def tap_source(selector):
        locate='''(sel=>{const e=document.querySelector(sel);e.scrollIntoView({block:"center",inline:"nearest"});const r=e.getBoundingClientRect(),x=r.x+r.width/2,y=r.y+r.height/2;const hit=document.elementFromPoint(x,y);return {x,y,hit:!!hit&&(e===hit||e.contains(hit)),target:hit?.id||hit?.className||""}})('''+json.dumps(selector)+')'
        point=None
        def ready():
            nonlocal point
            point=c.js(locate)
            return point and point['hit']
        check_retry(ready,'source field not touchable: '+selector,5)
        c.call('Input.dispatchTouchEvent',{'type':'touchStart','touchPoints':[dict(x=point['x'],y=point['y'])]})
        c.call('Input.dispatchTouchEvent',{'type':'touchEnd','touchPoints':[]})
    check_retry(lambda:c.js('document.getElementById("dock").inert && document.getElementById("app").classList.contains("source-editing")'),'fixed dock did not yield to source editing',5)
    for selector,value in [('#sourceTitle','QA authorized source'),('#sourceArtist','QA synthetic'),('#sourceUrl','https://localhost:18843/sona_saved.wav')]:
        tap_source(selector)
        check_retry(lambda:c.js('document.activeElement.id==='+json.dumps(selector[1:])),'source input focus wrong',4)
        c.call('Input.insertText',{'text':value})
        check_retry(lambda:c.js('document.querySelector('+json.dumps(selector)+').value==='+json.dumps(value)),'source input text not inserted',4)
    c.js('document.activeElement.blur()')
    time.sleep(.45)
    tap_source('#sourceAuthorized')
    check_retry(lambda:c.js('document.getElementById("sourceAuthorized").checked'),'source consent not checked',4)
    tap_source('#sourceSave')
    print('Source submission state:',c.js('({pending:pendingSource,status:document.getElementById("sourceStatus").textContent,playerOpen,mode})'))
    check_retry(lambda:c.js('state.sourceConfig.some(x=>x.name==="QA authorized source" && x.version===1)'),'source registry not saved',12)
    assert c.js('!JSON.stringify(state.sourceConfig).includes("localhost") && !JSON.stringify(state.authorized).includes("localhost")'), 'source URL leaked to web metadata'
    tap_source('#sourceList .source-track')
    check_retry(lambda:c.js('playerOpen && activeTrack.title==="QA authorized source" && state.playing && state.pos>0'),'saved source did not actually start',30)
    screenshot('06-configured-source')
    print('PASS: configured authorized source saved, redacted, and actual TLS playback advanced')

    (root/'result.json').write_text(json.dumps({'status':'pass','playback':screen,'checks':['real import','real advancing PCM','native pause','rapid hero reversal','no leftover clone','back']},ensure_ascii=False))
finally:
    screenshot('terminal')
    logs=adb('logcat','-d','-t','3000')
    (root/'logcat.txt').write_text(logs)
    print('\n'.join(line for line in logs.splitlines() if re.search(r'SonaImport|AndroidRuntime|FATAL EXCEPTION|ActivityTaskManager.*Displayed|DocumentsUI',line,re.I))[-12000:])
    try:
        tree=visible_texts()
        (root/'terminal.xml').write_text(ET.tostring(tree,encoding='unicode'))
        print('terminal UI:', [(n.attrib.get('text'),n.attrib.get('content-desc'),n.attrib.get('package')) for n in tree.iter('node') if n.attrib.get('text') or n.attrib.get('content-desc')][:35])
        print('terminal web UI:',c.js('({local:state.local.length, recent:state.recent.length, rows:document.querySelectorAll("#homeList .row").length, text:document.body.innerText.slice(-700)})'))
    except Exception as err:print('terminal diagnostic:',repr(err))
