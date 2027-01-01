"""Local synthetic UI regression; no external music or provider access."""
from pathlib import Path
from playwright.sync_api import sync_playwright
import math,json,os

HTML=Path(__file__).resolve().parents[1]/'app/src/main/assets/index.html'
TRACK={'id':'fixture','source':'local','title':'合成测试 · A Long Fixture Title For Truncation','artist':'合成测试艺人 · Fixture Artist','dur':20}
INIT='''t=>{window.sonaEvent('library',{local:[t],recent:[t],favorites:[],queue:[t],version:'1.0.2'});window.sonaEvent('playback',{song:t,playing:true,preparing:false,pos:1,duration:20,mode:0,error:''})}'''
TAPE='''()=>{window.heroTape=[];window.heroTapeStop=false;const time=performance.now();function f(){const a=[...flyMap].map(([key,r])=>({key,pose:{...r.pose},rect:(()=>{const b=r.node.getBoundingClientRect();return {x:b.x,y:b.y,w:b.width,h:b.height}})(),to:{...r.to},hidden:r.dest.classList.contains('hero-suppressed'),weights:r.layers.map(l=>l.weight),count:flyMap.size}));window.heroTape.push({dt:performance.now()-time,open:playerOpen,entries:a});if(!heroTapeStop)requestAnimationFrame(f)}requestAnimationFrame(f)}'''
def check_clean(page,opened):
    page.wait_for_function('()=>flyMap.size===0 && document.querySelectorAll(".hero-aux,.hero-suppressed").length===0')
    assert page.evaluate('playerOpen')==opened
    assert page.evaluate('getComputedStyle(document.querySelector("#play svg")).fill')=='rgb(255, 255, 255)'

def measure(page,opened):
    data=page.evaluate('''()=>{heroTapeStop=true;return heroTape}''')
    frames=[f for f in data if f['entries']]
    assert len(frames)>=6, len(frames)
    assert all(len(f['entries'])==4 for f in frames), 'shared element group lost members'
    assert all(max(abs(e['pose'][k]-e['rect'][k]) for k in ('x','y','w','h'))<1 for f in frames for e in f['entries']), 'overlay actual bounds not aligned with computed pose'
    assert all(e['hidden'] for f in frames for e in f['entries']), 'revealed destination before group finished'
    # Final frame prior to handoff must already be within small subpixel tolerance.
    terminal=frames[-1]['entries']
    for e in terminal:
        assert max(abs(e['pose'][k]-e['to'][k]) for k in ('x','y','w','h','font'))<2.0, (e['key'],e['pose'],e['to'])
        assert abs(sum(e['weights'])-1)<.005, e
    # The last fifth of each transform must not snap far on the last visible frame.
    for key in ('title','play'):
        tail=[next(e for e in f['entries'] if e['key']==key) for f in frames[-5:]]
        assert math.hypot(tail[-1]['pose']['x']-tail[-2]['pose']['x'],tail[-1]['pose']['y']-tail[-2]['pose']['y'])<3
    print('PASS', 'open' if opened else 'close',len(frames),'frames; exact endpoint and group ownership')

with sync_playwright() as p:
    browser=p.chromium.launch(executable_path=os.environ.get('SONA_CHROMIUM') or None,args=['--no-sandbox','--disable-dev-shm-usage'])
    for w,h in [(320,668),(390,844),(430,932)]:
        page=browser.new_page(viewport={'width':w,'height':h},device_scale_factor=2,has_touch=True,is_mobile=True)
        errors=[]
        page.on('pageerror',lambda e:errors.append(str(e)))
        page.goto(HTML.as_uri());page.evaluate(INIT,TRACK);page.wait_for_timeout(250)
        # Source mini SVG's real painted rect, and target rect; no transparent hitbox.
        source=page.locator('#miniPlay svg').bounding_box()
        page.evaluate(TAPE);page.locator('#miniOpen').tap()
        entry=page.evaluate('''()=>({pose:flyMap.get('play')?.from,clone:flyMap.get('play')?.layers[0].node.tagName})''')
        assert entry['clone']=='svg',entry
        assert abs(entry['pose']['w']-source['width'])<.5
        check_clean(page,True);measure(page,True)
        page.evaluate(TAPE);page.locator('#back').tap();check_clean(page,False);measure(page,False)
        # Incoming failure moves controls during flight; retarget must preserve current visible pose.
        page.evaluate(TAPE);page.locator('#miniOpen').tap();page.wait_for_timeout(140)
        page.evaluate('''t=>window.sonaEvent('playback',{song:t,playing:false,preparing:false,pos:0,duration:20,mode:0,error:'合成测试失败：没有可用音频',diagnostics:'仅合成测试'})''',TRACK)
        check_clean(page,True);measure(page,True)
        # Rapid reversal while the group is live.
        page.locator('#back').tap();page.wait_for_timeout(75)
        page.evaluate('''()=>{const a={...flyMap.get('title').pose};openPlayer(activeTrack,$('miniArtSlot'),state.queue,false);const r=flyMap.get('title');if(Math.abs(a.x-r.from.x)>.01||Math.abs(a.y-r.from.y)>.01)throw Error('reversal reset')}''')
        page.wait_for_timeout(80);page.evaluate('closePlayer()');check_clean(page,False)
        assert not errors,errors
        print('PASS viewport',w,h,'native-event retarget and reversal')
        page.close()
    reduced=browser.new_page(viewport={'width':390,'height':844},reduced_motion='reduce')
    reduced.goto(HTML.as_uri());reduced.evaluate(INIT,TRACK);reduced.locator('#miniOpen').click();check_clean(reduced,True);reduced.locator('#back').click();check_clean(reduced,False);print('PASS reduced motion')
    browser.close()
