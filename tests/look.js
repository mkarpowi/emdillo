// Looks at the real page in a real browser, one window after another. What the stand-in in dom.js cannot know: sizes, styles, and what lies on top of what.
var SIZES=[[320,640],[360,780],[412,915],[800,1100],[1280,800]],F=null,D=null,NTH=0;
function say(l){var r=new XMLHttpRequest();r.open('POST','/say',false);r.send(l)}
function ok(n,yes,got){say((yes?'ok   ':'FAIL ')+n+(yes?'':'   got: '+(typeof got==='string'?got:JSON.stringify(got))))}
function wait(ms){return new Promise(function(f){setTimeout(f,ms)})}

// what the page calls App: the real Core, on the other side
function bridge(W,id){
 W.onerror=function(m,s,l){ok('no error in the page',false,m+' '+s+':'+l)};
 function call(n,a){var r=new XMLHttpRequest(),l,x;r.open('POST','/call?'+id,false);r.send(['call',n].concat([].slice.call(a)).map(function(v){return encodeURIComponent(String(v))}).join('\t'));
  l=r.responseText.split('\n').map(decodeURIComponent);x=l[0];if(n==='oops')ok('no error in the page',false,a[0]);
  if(l[1])l[1].split('\n').forEach(function(e){var i=e.indexOf('\t');W.setTimeout(function(){W.on(e.slice(0,i),JSON.parse(e.slice(i+1)))},0)});
  if(x.slice(0,2)==='!!')throw new Error('App.'+n+': '+x);return x==='null'?null:x.charAt(0)==='='?x.slice(1):x==='true'}
 W.App=new Proxy({},{get:function(t,n){return function(){return call(n,arguments)}}});
}
function open1(state,w,h){return new Promise(function(f){if(F)F.remove();F=document.createElement('iframe');F.style.cssText='border:0;width:'+w+'px;height:'+h+'px';F.src='/page?'+state+'.'+(++NTH);
 F.onload=function(){D=F.contentDocument;D.fonts.ready.then(function(){return wait(250)}).then(f)};document.body.appendChild(F)})}
function $(i){return D.getElementById(i)}
// as a finger does it: at a place, and whatever lies there gets it
function tap(e){e.scrollIntoView({block:'center',inline:'center'});var r=e.getBoundingClientRect(),x=r.left+Math.min(r.width/2,60),y=r.top+r.height/2,at=D.elementFromPoint(x,y)||e;at.dispatchEvent(new F.contentWindow.MouseEvent('click',{bubbles:true,cancelable:true,clientX:x,clientY:y}));return wait(200)}
function shows(e){var r=e.getBoundingClientRect(),s=F.contentWindow.getComputedStyle(e);return r.width>0&&r.height>0&&s.visibility!=='hidden'&&s.opacity!=='0'}
function name(e){return (e.id?'#'+e.id:e.getAttribute('data-k')||e.className||e.tagName)+' "'+(e.textContent||e.getAttribute('aria-label')||'').trim().slice(0,24)+'"'}

/** Everything in there that can be tapped. short: what may end in an ellipsis, as a name can be of any length. */
function look(view,root,short){
 var W=F.contentWindow,bad=[],l=[].filter.call(root.querySelectorAll('button,select,input,textarea'),shows);
 l.forEach(function(e){e.scrollIntoView({block:'center',inline:'center'});var r=e.getBoundingClientRect(),at=D.elementFromPoint((r.left+r.right)/2,(r.top+r.bottom)/2);
  for(var p=e.parentNode,moved=false;p&&p.nodeType===1;p=p.parentNode)if(p.scrollLeft>0&&p.id!=='kit')moved=true;  // only the row of tools goes sideways
  if(moved||r.left<-1||r.right>W.innerWidth+1)bad.push(name(e)+' is off the screen');
  if(e.tagName==='BUTTON'&&(e.scrollWidth>e.clientWidth+1||e.scrollHeight>e.clientHeight+1)&&!(short&&e.matches(short)))bad.push(name(e)+' is cut off');
  if(!at||at!==e&&!e.contains(at))bad.push(name(e)+' is covered by '+(at?name(at):'nothing'));
  if(e.tagName!=='INPUT'&&(r.height<40||r.width<40))bad.push(name(e)+' is too small for a finger: '+Math.round(r.width)+' x '+Math.round(r.height))});
 if(D.documentElement.scrollWidth>W.innerWidth)bad.push('the page can be pushed sideways');
 ok(view+', '+W.innerWidth+' wide: '+l.length+' buttons and fields',l.length>0&&!bad.length,bad.length?bad.join('; '):'nothing to see')}

async function settings(what,short){await tap($('b-aa'));look('settings, '+what,$('aa'),short);await tap($('b-aa'))}
async function talk(what){await tap($('b-talk'));look('Talk, '+what,$('talk'));}
async function edit(){
 var l,t,s=' Typed in a browser.';await tap($('pen'));l=[].filter.call(D.querySelectorAll('#p>.p'),function(e){return /cliff path/.test(e.textContent)})[0];await tap(l);
 t=D.querySelector('#p textarea');ok('a tap on a paragraph opens it',!!t&&/\*cliff path\*/.test(t.value),t?t.value:'no field');if(!t)return;
 ok('all of its text can be seen',t.scrollHeight<=t.clientHeight+2&&t.scrollWidth<=t.clientWidth+1,[t.scrollHeight,t.clientHeight,t.scrollWidth,t.clientWidth]);look('writing',$('kit'));
 t.focus();t.setSelectionRange(t.value.length,t.value.length);D.execCommand('insertText',false,s);await wait(200);await tap(D.querySelector('#kit [data-k=x]'));
 ok('what is typed stands on the page',D.querySelectorAll('#p textarea').length===0&&$('p').textContent.indexOf(s.trim())>=0,$('p').textContent.slice(0,300));
 await tap($('sv'));ok('and in the file',F.contentWindow.App.file().indexOf('rocks below.'+s)>0,F.contentWindow.App.file().slice(0,300))}

(async function(){
 try{for(var i=0;i<SIZES.length;i++){var w=SIZES[i][0],h=SIZES[i][1];
  await open1('gpt',w,h);look('reading',$('bar'));ok('the words are not wider than the screen',$('p').getBoundingClientRect().right<=w&&$('p').scrollWidth<=$('p').clientWidth+1,[$('p').scrollWidth,$('p').clientWidth]);
  await settings('with ChatGPT','#m-in');await tap($('b-find'));look('finding',$('find'));await tap($('f-x'));
  await tap($('b-side'));look('files',$('side'),'#list button');await tap($('t-heads'));look('outline',$('side'),'#list button');
  await open1('gpt',w,h);await edit();await open1('gpt',w,h);await talk('with ChatGPT');
  await open1('claude',w,h);await settings('with Claude');await talk('with Claude');
  await open1('refused',w,h);await settings('with a key that was refused');await talk('with a key that was refused');
  await open1('new',w,h);await settings('without an account');await talk('without an account')}
 }catch(e){ok('the test itself',false,String(e)+' '+(e.stack||'').slice(0,400))}
 say('end')})();
