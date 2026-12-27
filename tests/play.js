// The offline APK must work despite preferences left by a previous full installation.
App.set('talk.off','');App.set('talk.voice','1');
ok('no Talk or account controls',has('alone')&&!id('talk')&&!id('b-talk')&&!id('m-t')&&!id('pill')&&!id('k-on'));
App.ears=App.models=App.voices=App.talk=App.signIn=App.account=function(){throw new Error('offline page used an integration')};
home();rpc('asked');id('b-aa').click();tick();
ok('privacy is reachable before opening a file',!id('aa').hidden&&id('privacy').textContent==='Privacy policy');
id('privacy').click();ok('privacy action reaches Android',/privacy/.test(rpc('asked')));goBack();
rpc('write','play.md','# Offline\n\nRead this.\n');rpc('folder');App.open(rpc('path','play.md'));tick();
key('k',{ctrlKey:true});key('m',{ctrlKey:true});tick();
ok('shortcuts cannot start a conversation',!talk&&!has('talking')&&!!doc);
id('b-aa').click();tick();id('privacy').click();ok('privacy stays available while editing',/privacy/.test(rpc('asked')));goBack();
ok('no microphone setting is changed',App.get('talk.voice')==='1');
