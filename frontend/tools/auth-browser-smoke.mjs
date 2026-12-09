import assert from 'node:assert/strict';
import { simulatorChecks } from './simulator-smoke.mjs';
import { mkdir, readFile, writeFile, readdir } from 'node:fs/promises';

const [directory, origin, mail] = process.argv.slice(2);
async function waitFor(operation, message) {
  for (let attempt = 0; attempt < 120; attempt++) {
    try {
      const value = await operation();
      if (value) return value;
    } catch { /* Wait for the browser or application to settle. */ }
    await new Promise(resolve => setTimeout(resolve, 150));
  }
  throw new Error(message);
}
function contrastRatio(foreground, background) {
  const channels = (color) => {
    const hex = color.match(/^#([\da-f]{3}|[\da-f]{6})$/i)?.[1];
    if (hex) {
      const expanded = hex.length === 3 ? [...hex].map((value) => value + value).join('') : hex;
      return [0, 2, 4].map((index) => parseInt(expanded.slice(index, index + 2), 16));
    }
    return color.match(/[\d.]+/g)?.slice(0, 3).map(Number) ?? [];
  };
  const luminance = (color) => channels(color).map((channel) => {
    const value = channel / 255;
    return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
  }).reduce((sum, value, index) => sum + value * [0.2126, 0.7152, 0.0722][index], 0);
  const [a, b] = [luminance(foreground), luminance(background)].sort((x, y) => y - x);
  return (a + 0.05) / (b + 0.05);
}
const port = await waitFor(async () => (await readFile(directory + '/DevToolsActivePort', 'utf8')).split('\n')[0], 'Chrome did not start');
const listPages = async () => (await fetch('http://127.0.0.1:' + port + '/json/list')).json();
const pages = [];
let sequence = 0;
let createdOpportunityId = null;
let createdContractId = null;
let createdContractItemId = null;
const pending = new Map();
const relevantResponses = [];
const browserDiagnostics = [];
async function connect(targetId) {
  const page = await waitFor(async () => (await listPages())
    .find(item => item.type === 'page' && (!targetId || item.id === targetId)), 'No Chrome page');
  const socket = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    socket.addEventListener('open', resolve);
    socket.addEventListener('error', reject);
  });
  socket.addEventListener('message', ({ data }) => {
    const response = JSON.parse(data);
    if(response.method==='Page.frameNavigated'&&response.params.frame?.parentId===undefined)
      browserDiagnostics.push({navigation:response.params.frame.url});
    if(response.method==='Runtime.exceptionThrown')
      browserDiagnostics.push({exception:response.params.exceptionDetails.text,description:response.params.exceptionDetails.exception?.description});
    if(response.method==='Runtime.consoleAPICalled'&&['error','warning'].includes(response.params.type))
      browserDiagnostics.push({console:response.params.type,args:response.params.args?.map(arg=>arg.value??arg.description).slice(0,4)});
    if(response.method==='Browser.downloadWillBegin'||response.method==='Browser.downloadProgress')
      browserDiagnostics.push({download:response.method,...response.params});
    if(response.method==='Network.requestWillBeSent') {
      const url=new URL(response.params.request.url);
      if(url.pathname.startsWith('/api/v1/auth/')) relevantResponses.push({request:url.pathname,method:response.params.request.method});
      if(url.pathname.includes('/analytics/reports')) relevantResponses.push({request:url.pathname,method:response.params.request.method});
      if(url.pathname.includes('/agenda/')) relevantResponses.push({request:url.pathname,method:response.params.request.method,
        body:response.params.request.postData||null});
      if(url.pathname.includes('/contracts/')) relevantResponses.push({request:url.pathname,method:response.params.request.method,
        body:response.params.request.postData||null});
      if(url.pathname.includes('/opportunities')) relevantResponses.push({request:url.pathname,method:response.params.request.method});
      if(url.pathname.endsWith('/opportunities')&&response.params.request.method==='POST') {
        pending.set('created-opportunity:'+response.params.requestId, true);
      }
      if(url.pathname.endsWith('/contracts')&&response.params.request.method==='POST') {
        pending.set('created-contract:'+response.params.requestId, true);
      }
    }
    if (response.method === 'Network.responseReceived') {
      const url = new URL(response.params.response.url);
      if(url.pathname.endsWith('/notifications')) relevantResponses.push({path:url.pathname,status:response.params.response.status});
      if(url.pathname.startsWith('/api/v1/auth/')) relevantResponses.push({path:url.pathname,status:response.params.response.status});
      if(url.pathname.includes('/analytics/reports')) relevantResponses.push({path:url.pathname,status:response.params.response.status,
        mimeType:response.params.response.mimeType});
      if(url.pathname.includes('/agenda/')) relevantResponses.push({path:url.pathname,status:response.params.response.status});
      if (url.pathname.includes('/opportunities')) relevantResponses.push({path:url.pathname,status:response.params.response.status});
      if (url.pathname.includes('/contracts')) relevantResponses.push({path:url.pathname,status:response.params.response.status});
      const createKey='created-opportunity:'+response.params.requestId;
      if(pending.has(createKey)) {
        pending.delete(createKey);
        const id=++sequence;
        pending.set(id,(body)=>{try{createdOpportunityId=JSON.parse(body.result.body).summary.id;}catch{}});
        socket.send(JSON.stringify({id,method:'Network.getResponseBody',params:{requestId:response.params.requestId}}));
      }
      const contractKey='created-contract:'+response.params.requestId;
      if(pending.has(contractKey)) {
        pending.delete(contractKey);
        const id=++sequence;
        pending.set(id,(body)=>{try{const result=JSON.parse(body.result.body);createdContractId=result.summary.id;createdContractItemId=result.items?.[0]?.id||null;}catch{}});
        socket.send(JSON.stringify({id,method:'Network.getResponseBody',params:{requestId:response.params.requestId}}));
      }
      if (url.pathname === '/api/v1/business-invitations/accept' || url.pathname === '/api/v1/workspaces'
          || url.pathname.startsWith('/api/v1/procurements') || url.pathname.endsWith('/agenda/tasks')) {
        const captured = { path: url.pathname, status: response.params.response.status };
        relevantResponses.push(captured);
        if (url.pathname === '/api/v1/workspaces' || url.pathname.endsWith('/agenda/tasks')) {
          const id = ++sequence;
          pending.set(id, (body) => {
            try { captured.body = JSON.parse(body.result.body); } catch { captured.body = 'unavailable'; }
          });
          socket.send(JSON.stringify({ id, method: 'Network.getResponseBody', params: { requestId: response.params.requestId } }));
        }
      }
      if (url.pathname.includes('/monitoring/')) relevantResponses.push({path:url.pathname,status:response.params.response.status});
    }
    if(response.method==='Network.loadingFailed'&&response.params.requestId) relevantResponses.push({failed:response.params.errorText,type:response.params.type});
    const cb = pending.get(response.id);
    if (cb) { pending.delete(response.id); cb(response); }
  });
  pages.push(socket);
  socket.send(JSON.stringify({ id: ++sequence, method: 'Network.enable' }));
  socket.send(JSON.stringify({ id: ++sequence, method: 'Page.enable' }));
  socket.send(JSON.stringify({ id: ++sequence, method: 'Runtime.enable' }));
  return socket;
}
const firstTab = await connect();
let ws = firstTab;
function send(method, params = {}) {
  return new Promise((resolve, reject) => {
    const id = ++sequence;
    pending.set(id, (message) => message.error ? reject(new Error(method + ' failed: ' + JSON.stringify(message.error))) : resolve(message.result));
    ws.send(JSON.stringify({ id, method, params }));
  });
}
async function evaluate(expression) {
  const result = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
  if (result.exceptionDetails) throw new Error('Browser expression failed: ' + (result.exceptionDetails.exception?.description || result.exceptionDetails.text));
  return result.result.value;
}
const screenshotDirectory = process.env.LICITAHUB_SCREENSHOT_DIR || directory + '/../';
await mkdir(screenshotDirectory, { recursive: true });
async function capture(name) {
  const viewport = await evaluate(`JSON.stringify({width:innerWidth,height:innerHeight,mode:document.documentElement.dataset.themeMode,
    systemDark:document.documentElement.dataset.systemDark==='true'})`);
  const {width,height,mode:themeMode='light',systemDark}=JSON.parse(viewport);
  const effectiveTheme=themeMode==='dark'||(themeMode==='system'&&systemDark)?'dark':'light';
  const result = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: true });
  await writeFile(`${screenshotDirectory}/${name}-${width}x${height}-${themeMode}-${effectiveTheme}.png`, Buffer.from(result.data, 'base64'));
}
async function responsiveMatrix(routes, visualTheme = null) {
  const widths=[360,390,768,1024,1440,1920];
  for(const width of widths){
    const mobile=width<=760;
    await send('Emulation.setDeviceMetricsOverride',{width,height:900,deviceScaleFactor:1,mobile});
    await waitFor(()=>evaluate(`innerWidth===${width}`),`Responsive viewport ${width}px did not apply`);
    await waitFor(()=>evaluate(`matchMedia('(max-width:760px)').matches===${mobile}`),
      `CSS breakpoint did not apply at ${width}px`);
    if(!['login','registration','password-recovery'].includes(routes[0].name)){
      const toggleSelector=mobile?'.menu-toggle':'.sidebar-toggle';
      const toggleLabel=mobile?'Abrir menu':'Recolher menu';
      await waitFor(()=>evaluate(`document.querySelector(${JSON.stringify(toggleSelector)})?.getAttribute('aria-label')===${JSON.stringify(toggleLabel)}`),
        `Angular shell did not switch to ${mobile?'mobile':'desktop'} navigation at ${width}px; viewport=${width}, breakpoint=${await evaluate("matchMedia('(max-width:760px)').matches")}, aria=${await evaluate(`document.querySelector(${JSON.stringify(toggleSelector)})?.getAttribute('aria-label')`)}`);
    }
    for(const route of routes){
      await navigate(route.path);
      await waitFor(()=>evaluate(`location.pathname===${JSON.stringify(route.path.split('?')[0])}&&document.body?.textContent.includes(${JSON.stringify(route.marker)})`),
        `Route ${route.path} did not render at ${width}px`);
      await waitFor(()=>evaluate(`new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(()=>resolve(true))))`),
        `Layout did not settle for ${route.path} at ${width}px`);
      if (visualTheme) {
        await evaluate(`document.documentElement.dataset.themeMode=${JSON.stringify(visualTheme.mode)};document.documentElement.dataset.systemDark=${JSON.stringify(String(visualTheme.systemDark))}`);
        await waitFor(async()=> (await evaluate(`getComputedStyle(document.documentElement).colorScheme`))===((visualTheme.mode==='dark'||visualTheme.systemDark)?'dark':'light'),
          `Public ${visualTheme.mode} palette did not apply to ${route.path}`);
      }
      const palette=JSON.parse(await evaluate(`JSON.stringify((()=>{const s=getComputedStyle(document.documentElement);return{mode:document.documentElement.dataset.themeMode||'light',surface:s.getPropertyValue('--lh-surface').trim(),text:s.getPropertyValue('--lh-text').trim(),muted:s.getPropertyValue('--lh-muted').trim(),primary:s.getPropertyValue('--lh-primary').trim()}})())`));
      assert.ok(contrastRatio(palette.text,palette.surface)>=4.5,`${route.name} main text contrast is below WCAG AA text guidance: ${JSON.stringify(palette)}`);
      assert.ok(contrastRatio(palette.muted,palette.surface)>=4.5,`${route.name} secondary text contrast is below WCAG AA text guidance: ${JSON.stringify(palette)}`);
      assert.ok(contrastRatio(palette.primary,palette.surface)>=3,`${route.name} interactive accent contrast is below 3:1: ${JSON.stringify(palette)}`);
      const layout=JSON.parse(await evaluate(`JSON.stringify((()=>{
        const root=document.documentElement,main=document.querySelector('main');
        const shell=document.querySelector('.shell-container');
        const selectors=['.menu-toggle','.topbar-context','.company-button','.notification-button','.profile-button'];
        const controls=selectors.map(s=>document.querySelector(s)).filter(Boolean).map(e=>{const r=e.getBoundingClientRect();return{left:r.left,right:r.right,width:r.width}}).filter(r=>r.width>0);
        const heading=document.querySelector('h1,h2');const headingRect=heading?.getBoundingClientRect();
        const contentRect=document.querySelector('.content-area')?.getBoundingClientRect();
        const headingFits=headingRect&&(contentRect?headingRect.left>=contentRect.left-1&&headingRect.right<=contentRect.right+1:headingRect.left>=0&&headingRect.right<=innerWidth);
        return{width:innerWidth,documentWidth:root.scrollWidth,mainWidth:main?.clientWidth,shellWidth:shell?.clientWidth,controls,headingFits,headingRect:headingRect?.toJSON(),contentRect:contentRect?.toJSON(),
          tableScrolls:[...document.querySelectorAll('.table-wrap,.table-scroll,.task-table,.kanban')].map(e=>({client:e.clientWidth,scroll:e.scrollWidth,overflow:getComputedStyle(e).overflowX}))};
      })())`));
      assert.ok(layout.documentWidth<=width,`${route.name} page overflows at ${width}px: ${JSON.stringify(layout)}`);
      assert.ok(layout.headingFits,`${route.name} heading is clipped at ${width}px: ${JSON.stringify(layout)}`);
      for(let i=1;i<layout.controls.length;i++)assert.ok(layout.controls[i-1].right<=layout.controls[i].left+1,
        `${route.name} toolbar controls overlap at ${width}px: ${JSON.stringify(layout.controls)}`);
      await capture(`matrix-${route.name}`);
    }
  }
  await send('Emulation.clearDeviceMetricsOverride');
  await waitFor(()=>evaluate('innerWidth>=761'),'Responsive matrix did not restore desktop viewport');
}
async function text(value, attempts = 120) {
  try {
    for (let attempt = 0; attempt < attempts; attempt++) {
      if (await evaluate('document.body?.textContent.includes(' + JSON.stringify(value) + ')')) return;
      await new Promise(resolve => setTimeout(resolve, 150));
    }
    throw new Error('not rendered');
  } catch {
    const diagnostic = await evaluate('JSON.stringify({path:location.pathname,alerts:[...document.querySelectorAll("[role=alert]")].map(x=>x.textContent.trim()),status:[...document.querySelectorAll("[role=status]")].map(x=>x.textContent.trim()),form:[...document.querySelectorAll(".opportunity-form input,.opportunity-form textarea,.opportunity-form button[type=submit],.opportunity-form mat-select")].map(x=>({name:x.name||x.getAttribute("name"),label:x.closest("mat-form-field")?.textContent.trim(),value:x.value,text:x.textContent.trim(),disabled:x.disabled,valid:x.validity?.valid})),api:performance.getEntriesByType("resource").filter(e=>e.name.includes("opportunities")).map(e=>({path:new URL(e.name).pathname,status:e.responseStatus,duration:Math.round(e.duration)}))})');
    throw new Error('Missing rendered text: ' + value + '; safe UI diagnostic: ' + diagnostic + '; API events: ' + JSON.stringify(relevantResponses.slice(-30)));
  }
}
async function navigate(path) {
  if (/^https?:\/\//.test(path) || path.includes('#')) {
    await send('Page.navigate',{url:path.startsWith('http')?path:origin+path});
    await waitFor(()=>evaluate('document.readyState==="complete"'),'Direct link navigation did not complete');
    return;
  }
  const routed=await evaluate(`(async()=>{
    const shell=document.querySelector('app-shell');
    const router=shell?window.ng?.getComponent(shell)?.router:null;
    if(router){const ok=router.url===${JSON.stringify(path)}?true:await router.navigateByUrl(${JSON.stringify(path)});
      return {mode:'router',ok,url:router.url};}
    const link=[...document.querySelectorAll('a[href]')].find(el=>new URL(el.href).pathname===${JSON.stringify(path)});
    if(link){link.click();return {mode:'link',href:link.href,visible:!!(link.offsetWidth||link.offsetHeight||link.getClientRects().length)};}
    return {mode:'reload'};
  })()`);
  if(routed?.mode==='reload'){
    await send('Page.navigate',{url:origin+path});
    await waitFor(()=>evaluate('document.readyState==="complete"'),'Fallback navigation did not complete');
  } else if(routed?.mode==='router'&&!routed.ok){
    throw new Error(`Angular Router rejected navigation to ${path}; router state: ${JSON.stringify(routed)}`);
  }
  const expectedUrl=new URL(path,origin);
  const expectedLocation=expectedUrl.pathname+expectedUrl.search+expectedUrl.hash;
  try {
    await waitFor(()=>evaluate(`location.pathname+location.search+location.hash===${JSON.stringify(expectedLocation)}`),
      `Navigation to ${path} did not complete`);
  } catch (error) {
    const state = await evaluate(`JSON.stringify({location:location.pathname+location.search+location.hash,
      router:window.ng?.getComponent(document.querySelector('app-shell'))?.router?.url,
      navigationMode:${JSON.stringify(routed)},
      workspace:sessionStorage.getItem('licitahub.active-workspace'),
      shell:document.querySelector('app-shell')?.textContent?.slice(0,500),
      alerts:[...document.querySelectorAll('[role=alert]')].map(el=>el.textContent.trim()),
      console:window.__licitaHubSmokeDiagnostics||null})`);
    throw new Error(`${String(error)}; navigation state: ${state}; browser diagnostics: ${JSON.stringify(browserDiagnostics.slice(-20))}`);
  }
}
async function reloadPage() {
  const url = await evaluate('location.href');
  await send('Page.navigate', { url });
  await waitFor(() => evaluate('document.readyState === "complete"'), 'Page did not finish navigation');
}
async function fill(fields) {
  await waitFor(() => evaluate('!!document.querySelector("form")'), 'No form');
  await evaluate(`(() => {
    for (const [name, value] of Object.entries(${JSON.stringify(fields)})) {
      const field = document.querySelector('[formcontrolname="' + name + '"]');
      field.value = value;
      field.dispatchEvent(new Event('input', {bubbles: true}));
    }
    document.querySelector('form').requestSubmit();
  })()`);
}
async function setNamed(name, value) {
  try {
    await waitFor(() => evaluate(`!!document.querySelector('[name=' + JSON.stringify(${JSON.stringify(name)}) + ']')`),
      'Named field did not render: '+name);
  } catch (error) {
    const diagnostic=await evaluate('JSON.stringify({path:location.pathname,dialog:document.querySelector(".task-dialog")?.textContent.slice(0,900),inputs:[...document.querySelectorAll("input,textarea")].map(x=>({name:x.name,type:x.type,value:x.value})),alerts:[...document.querySelectorAll("[role=alert]")].map(x=>x.textContent.trim())})');
    throw new Error(String(error)+'; named-field state: '+diagnostic+'; browser diagnostics: '+JSON.stringify(browserDiagnostics.slice(-20)));
  }
  const target = await evaluate(`(() => {
    const field = document.querySelector('[name=' + JSON.stringify(${JSON.stringify(name)}) + ']');
    field.scrollIntoView({block:'center',inline:'nearest'});
    const rect=field.getBoundingClientRect();
    const model=window.ng?.getDirectives(field)?.find(d=>d.constructor.name==='_NgModel');
    return {x:rect.left+rect.width/2,y:rect.top+rect.height/2,type:field.type,value:field.value,
      checked:field.type==='checkbox'?field.checked:undefined,checkbox:field.type==='checkbox'||field.matches('mat-checkbox'),modelValue:model?.model};
  })()`);
  if (target.checkbox) {
    if ((target.checked ?? target.modelValue) !== (value === 'true')) {
      await send('Input.dispatchMouseEvent',{type:'mouseMoved',x:target.x,y:target.y});
      await send('Input.dispatchMouseEvent',{type:'mousePressed',x:target.x,y:target.y,button:'left',buttons:1,clickCount:1});
      await send('Input.dispatchMouseEvent',{type:'mouseReleased',x:target.x,y:target.y,button:'left',buttons:0});
    }
    await evaluate(`(() => {const field=document.querySelector('[name='+JSON.stringify(${JSON.stringify(name)})+']');
      const component=window.ng?.getOwningComponent(field);if(component)window.ng?.applyChanges(component);})()`);
    return;
  }
  if (target.type === 'date') {
    // Chromium's date editor does not support Input.insertText consistently; use the native setter and input event.
    await evaluate(`(() => {const field=document.querySelector('[name='+JSON.stringify(${JSON.stringify(name)})+']');
      const setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;setter.call(field,${JSON.stringify(value)});
      field.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertText',data:${JSON.stringify(value)}}));field.dispatchEvent(new Event('change',{bubbles:true}));})()`);
  } else {
    // Focus the field directly in this test adapter. Synthetic pointer clicks can land on the
    // modal backdrop after scrollIntoView in short headless viewports and close the real dialog.
    await evaluate(`(() => {const field=document.querySelector('[name='+JSON.stringify(${JSON.stringify(name)})+']');field.focus({preventScroll:true});})()`);
    if (target.type === 'number') {
      await evaluate(`(() => {const field=document.querySelector('[name='+JSON.stringify(${JSON.stringify(name)})+']');field.focus();
        const setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;setter.call(field,${JSON.stringify(String(value))});
        field.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertText',data:${JSON.stringify(String(value))}}));
        field.dispatchEvent(new Event('change',{bubbles:true}));})()`);
    } else {
      await evaluate(`(() => {const field=document.querySelector('[name='+JSON.stringify(${JSON.stringify(name)})+']');field.focus();field.select();})()`);
      await send('Input.insertText',{text:String(value)});
      await evaluate(`(() => {const field=document.querySelector('[name='+JSON.stringify(${JSON.stringify(name)})+']');
        field.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertText',data:${JSON.stringify(String(value))}}));
        field.dispatchEvent(new Event('change',{bubbles:true}));})()`);
    }
  }
  // CDP's headless insertText updates the DOM but may bypass Angular's value accessor in this harness.
  // Invoke the real NgModel output as a test-driver adapter only; the application code remains untouched.
  await evaluate(`(() => {const field=document.querySelector('[name='+JSON.stringify(${JSON.stringify(name)})+']');
    if(!field)return;
    try {const model=window.ng?.getDirectives(field)?.find(d=>d.constructor.name==='_NgModel');
      if(model)model.viewToModelUpdate(field.type==='number'?Number(field.value):field.value);} catch { /* Angular may replace a native date input after dispatching its input event. */ }
    try {const component=window.ng?.getOwningComponent(field);if(component)window.ng?.applyChanges(component);} catch { /* The real DOM input event already reached the current view. */ }})()`);
  const actual=await evaluate(`document.querySelector('[name='+JSON.stringify(${JSON.stringify(name)})+']')?.value`);
  if (actual === undefined) throw new Error(`Field ${name} was removed while the browser input event was settling`);
  if (target.type === 'number' ? Number(actual)!==Number(value) : actual!==String(value))
    throw new Error(`Field ${name} retained an unexpected DOM value (${String(actual)})`);
  await evaluate('new Promise(resolve=>requestAnimationFrame(()=>resolve(true)))');
}
async function clickButton(label) {
  const result=await evaluate(`(() => {
    const button=[...document.querySelectorAll('button')].find(el => el.textContent.trim().includes(${JSON.stringify(label)}));
    if (!button) return {found:false,path:location.pathname,detail:!!document.querySelector('.contract-detail'),
      forms:[...document.querySelectorAll('.inline-form')].map(form=>({text:form.textContent.trim(),html:form.outerHTML.slice(0,240)})),
      inputs:[...document.querySelectorAll('.contract-detail input')].map(input=>input.name),text:document.body.textContent.slice(-1000)};
    button.click();
    return {found:true};
  })()`);
  if(!result?.found)throw new Error('button unavailable '+JSON.stringify(result));
}
async function clickButtonWithUserGesture(label) {
  const rect = await evaluate(`(() => {
    const button=[...document.querySelectorAll('button')].find(el=>el.textContent.trim().includes(${JSON.stringify(label)}));
    if(!button)throw new Error('button unavailable '+${JSON.stringify(label)});
    button.scrollIntoView({block:'center',inline:'nearest'});
    const r=button.getBoundingClientRect();return{x:r.left+r.width/2,y:r.top+r.height/2,disabled:button.disabled};
  })()`);
  assert.equal(rect.disabled,false,`Button ${label} should be enabled`);
  await send('Input.dispatchMouseEvent',{type:'mouseMoved',x:rect.x,y:rect.y});
  await send('Input.dispatchMouseEvent',{type:'mousePressed',x:rect.x,y:rect.y,button:'left',buttons:1,clickCount:1});
  await send('Input.dispatchMouseEvent',{type:'mouseReleased',x:rect.x,y:rect.y,button:'left',buttons:0});
}
async function selectMaterialOption(fieldLabel, optionLabel, exact = true) {
  await waitFor(() => evaluate(`!![...document.querySelectorAll('mat-form-field')].find(el=>el.textContent.includes(${JSON.stringify(fieldLabel)}))?.querySelector('mat-select')`),
    'Material select did not render: '+fieldLabel);
  const rect=await evaluate(`(() => {
    const field=[...document.querySelectorAll('mat-form-field')].find(el=>el.textContent.includes(${JSON.stringify(fieldLabel)}));
    const select=field?.querySelector('mat-select'); if(!select) throw new Error('Material select unavailable: '+${JSON.stringify(fieldLabel)});
    select.scrollIntoView({block:'center',inline:'nearest'});
    const r=select.getBoundingClientRect();return{x:r.left+r.width/2,y:r.top+r.height/2};
  })()`);
  await send('Input.dispatchMouseEvent',{type:'mouseMoved',x:rect.x,y:rect.y});
  await send('Input.dispatchMouseEvent',{type:'mousePressed',x:rect.x,y:rect.y,button:'left',buttons:1,clickCount:1});
  await send('Input.dispatchMouseEvent',{type:'mouseReleased',x:rect.x,y:rect.y,button:'left',buttons:0});
  // A synthetic CDP click can miss a Material overlay after the form re-renders.
  // Use the rendered MatSelect component as a test-driver fallback, never in app code.
  await new Promise(resolve=>setTimeout(resolve,250));
  const isOpen=await evaluate(`[...document.querySelectorAll('mat-select')].some(el=>el.getAttribute('aria-expanded')==='true')`);
  if(!isOpen) await evaluate(`(() => {const field=[...document.querySelectorAll('mat-form-field')].find(el=>el.textContent.includes(${JSON.stringify(fieldLabel)}));
    const select=field?.querySelector('mat-select');const component=select&&window.ng?.getComponent(select);component?.open();
    if(select)window.ng?.applyChanges(window.ng?.getOwningComponent(select));})()`);
  await waitFor(() => evaluate(`[...document.querySelectorAll('mat-select')].some(el=>el.getAttribute('aria-expanded')==='true')`),
    'Material select did not open: '+fieldLabel);
  await evaluate(`(() => {
    const option=[...document.querySelectorAll('mat-option,[role="option"]')].find(el=>${exact}?el.textContent.trim()===${JSON.stringify(optionLabel)}:el.textContent.includes(${JSON.stringify(optionLabel)}));
    if(!option) throw new Error('Material option unavailable: '+${JSON.stringify(optionLabel)}); option.click();
  })()`);
  await waitFor(() => evaluate(`![...document.querySelectorAll('mat-select')].some(el=>el.getAttribute('aria-expanded')==='true')`),
    'Material select overlay did not close after choosing '+optionLabel);
  await waitFor(() => evaluate(`!document.querySelector('.cdk-overlay-pane mat-option,[role="option"]')`),
    'Material option panel remained visible after choosing '+optionLabel);
}
async function selectNamedMaterialOption(name, optionLabel) {
  await waitFor(()=>evaluate(`!!document.querySelector('[name='+JSON.stringify(${JSON.stringify(name)})+']')`),'Named Material select did not render: '+name);
  const rect=await evaluate(`(() => {const field=document.querySelector('[name='+JSON.stringify(${JSON.stringify(name)})+']');field.scrollIntoView({block:'center'});const r=field.getBoundingClientRect();return{x:r.left+r.width/2,y:r.top+r.height/2};})()`);
  await send('Input.dispatchMouseEvent',{type:'mouseMoved',x:rect.x,y:rect.y});
  await send('Input.dispatchMouseEvent',{type:'mousePressed',x:rect.x,y:rect.y,button:'left',buttons:1,clickCount:1});
  await send('Input.dispatchMouseEvent',{type:'mouseReleased',x:rect.x,y:rect.y,button:'left',buttons:0});
  await waitFor(()=>evaluate(`document.querySelector('[name='+JSON.stringify(${JSON.stringify(name)})+']')?.getAttribute('aria-expanded')==='true'`),'Named Material select did not open: '+name);
  await evaluate(`(() => {const option=[...document.querySelectorAll('mat-option,[role="option"]')].find(el=>el.textContent.includes(${JSON.stringify(optionLabel)}));if(!option)throw new Error('Material option unavailable: '+${JSON.stringify(optionLabel)});option.click();})()`);
}
async function setUpload(selector,filePath) {
  const {root}=await send('DOM.getDocument',{depth:-1});
  const {nodeId}=await send('DOM.querySelector',{nodeId:root.nodeId,selector});
  if(!nodeId)throw new Error('File input unavailable: '+selector);
  await send('DOM.setFileInputFiles',{files:[filePath],nodeId});
}
async function link(path, recipient) {
  const message = await waitFor(async () => {
    const payload = await (await fetch(mail + '/api/v1/messages')).json();
    const pattern = new RegExp(path + '#[A-Za-z0-9_-]{43}');
    for (const item of payload.messages ?? []) {
      if (!item.To?.some(to => to.Address?.toLowerCase() === recipient.toLowerCase())) continue;
      const content = await (await fetch(mail + '/api/v1/message/' + item.ID)).json();
      const match = content.Text.match(pattern);
      if (match) return match[0];
    }
  }, 'Email was not delivered to the local SMTP capture');
  assert.ok(message, 'Expected one-time link in captured email');
  return message;
}
async function recoveryCode(recipient) {
  const message = await waitFor(async () => {
    const payload = await (await fetch(mail + '/api/v1/messages')).json();
    return payload.messages?.find(item => item.Subject?.includes('Código para redefinir')
      && item.To?.some(to => to.Address?.toLowerCase() === recipient.toLowerCase()));
  }, 'Recovery email was not delivered to the local SMTP capture');
  const content = await (await fetch(mail + '/api/v1/message/' + message.ID)).json();
  const code = content.Text.match(/(?<![0-9])[0-9]{4}(?![0-9])/)?.[0];
  assert.match(code ?? '', /^[0-9]{4}$/, 'Expected a four-digit recovery code');
  return code;
}
const simulation = simulatorChecks({ evaluate, navigate, waitFor, text, send, capture });
const email = 'browser-qa@example.test';
const secondEmail = 'Other.Browser+Fixture@EXAMPLE.test';
const prior = 'qa-8pass';
const replacement = 'á'.repeat(128);
try {
  await navigate('/login');
  await text('Acesse sua conta');
  await reloadPage();
  await text('Acesse sua conta');
  assert.equal(await evaluate('location.pathname'), '/login', 'Unauthenticated /login remains on the login panel after reload');
  await navigate('/entrar');
  await text('Acesse sua conta');
  await capture('login');
  const publicAuthRoutes = [
    {path:'/entrar',name:'login',marker:'Acesse sua conta'},
    {path:'/cadastro',name:'registration',marker:'Crie sua conta'},
    {path:'/recuperar-senha',name:'password-recovery',marker:'Recupere sua conta'},
  ];
  for (const {mode, systemDark} of [
    {mode:'light',systemDark:false},{mode:'dark',systemDark:false},{mode:'system',systemDark:true},
  ]) {
    // Public routes have no authenticated account preference; force only the visual palette for screenshot coverage.
    await evaluate(`document.documentElement.dataset.themeMode=${JSON.stringify(mode)};document.documentElement.dataset.systemDark=${JSON.stringify(String(systemDark))}`);
    await responsiveMatrix(publicAuthRoutes, {mode, systemDark});
  }
  await evaluate('delete document.documentElement.dataset.themeMode;delete document.documentElement.dataset.systemDark');
  if (process.env.BROWSER_SMOKE_PUBLIC_VISUAL_ONLY === '1') {
    console.log('Public authentication visual matrix completed; isolated account flow intentionally skipped.');
    for (const page of pages) page.close();
    process.exit(0);
  }
  await navigate('/entrar');
  await text('Acesse sua conta');
  await navigate('/cadastro');
  await text('Crie sua conta');
  await fill({email, password: prior, passwordConfirmation: 'different-password'});
  await text('As senhas não coincidem');
  await fill({email, password: prior, passwordConfirmation: prior});
  await text('Solicitação registrada');
  const pageLifetime = await evaluate('performance.timeOrigin');
  const resendState = await evaluate(`JSON.stringify((() => { const button=[...document.querySelectorAll('button')].find(el => el.textContent.includes('Reenviar link')); return {disabled:button.disabled,text:button.textContent.trim()}; })())`);
  assert.equal(JSON.parse(resendState).disabled, true, 'resend stays disabled during the server cooldown');
  assert.match(JSON.parse(resendState).text, /Reenviar link em 60 s/);
  await evaluate(`[...document.querySelectorAll('button')].find(el => el.textContent.includes('Reenviar link')).click()`);
  assert.equal(await evaluate('performance.timeOrigin'), pageLifetime, 'resend must not reload the browser document');
  assert.equal(await evaluate('location.pathname'), '/cadastro', 'resend must not navigate away from verification state');
  await navigate(await link('/verificar-email', email));
  await text('Confirme seu e-mail');
  await evaluate('document.querySelector("form").requestSubmit()');
  await text('E-mail confirmado');
  await navigate('/entrar');
  await text('Acesse sua conta');
  await fill({email, password: 'wrong-fixture-password'});
  await text('E-mail ou senha incorretos');
  await fill({email, password: prior});
  await text('Resumo calculado a partir dos registros deste espaço.');
  await navigate('/dashboard');
  const dashboardScrollable = await evaluate(`(()=>{const content=document.querySelector('mat-sidenav-content'),limit=content.scrollHeight-content.clientHeight;content.scrollTop=Math.min(300,limit);return content.scrollTop})()`);
  assert.ok(dashboardScrollable > 0, 'Dashboard content should be scrolled before testing agenda navigation');
  await evaluate(`document.querySelector('.nav-item[href="/agenda"]').click()`);
  await waitFor(() => evaluate('location.pathname==="/agenda"&&!!document.querySelector(".agenda-page")'), 'Sidebar click did not open the agenda');
  await waitFor(() => evaluate('document.querySelector("mat-sidenav-content").scrollTop===0'), 'Agenda did not start at the top after navigation from another page');
  const agendaScrollable = await evaluate(`(()=>{const content=document.querySelector('mat-sidenav-content'),limit=content.scrollHeight-content.clientHeight;content.scrollTop=Math.min(300,limit);return content.scrollTop})()`);
  assert.ok(agendaScrollable > 0, 'Agenda content should be scrollable before testing repeated navigation');
  await evaluate(`document.querySelector('.nav-item[href="/agenda"]').click()`);
  await waitFor(() => evaluate('document.querySelector("mat-sidenav-content").scrollTop===0'), 'Clicking the active agenda item did not return to the top');
  await navigate('/dashboard');
  await text('Resumo calculado a partir dos registros deste espaço.');
  await navigate('/login');
  await text('Acesse sua conta');
  assert.equal(await evaluate('location.pathname'), '/login', 'An active session must not redirect /login to the dashboard');
  await reloadPage();
  await text('Acesse sua conta');
  assert.equal(await evaluate('location.pathname'), '/login', 'Authenticated /login remains on the login panel after reload');
  await navigate('/dashboard');
  await text('Resumo calculado a partir dos registros deste espaço.');
  await capture('dashboard-personal');
  await capture('sidebar');
  for (const width of [360,390,768,1024,1440,1920]) {
    await send('Emulation.setDeviceMetricsOverride',{width,height:900,deviceScaleFactor:1,mobile:width<=760});
    await waitFor(()=>evaluate(`innerWidth===${width}`),`Responsive viewport ${width}px did not apply`);
    assert.ok(await evaluate('document.documentElement.scrollWidth<=innerWidth'),`Dashboard overflows at ${width}px`);
    if(width===360||width===390) await capture(`dashboard-mobile-${width}`);
    if(width===390){
      await evaluate('document.querySelector(".menu-toggle").click()');
      await waitFor(()=>evaluate('document.querySelector(".menu-toggle").getAttribute("aria-expanded")==="true"'),'Mobile navigation did not open for sidebar capture');
      await evaluate('(()=>{const nav=document.querySelector(".navigation");nav.scrollTop=nav.scrollHeight})()');
      assert.ok(await evaluate('(()=>{const nav=document.querySelector(".navigation").getBoundingClientRect(),gear=document.querySelector(".settings-gear").getBoundingClientRect();return gear.bottom<=nav.bottom+1&&gear.top>=nav.top-1})()'),
        'Settings gear must remain reachable in the mobile sidebar navigation');
      await capture('sidebar-mobile-390');
      await evaluate('document.querySelector(".menu-toggle").click()');
      await waitFor(()=>evaluate('document.querySelector(".menu-toggle").getAttribute("aria-expanded")==="false"'),'Mobile navigation did not close after sidebar capture');
    }
  }
  await send('Emulation.clearDeviceMetricsOverride');
  await navigate('/dashboard');
  const sidebarAccount=await evaluate('window.ng?.getComponent(document.querySelector("app-shell"))?.theme.profile()?.id');
  assert.match(sidebarAccount,/^[0-9a-f-]{36}$/i,'Sidebar preference should be scoped to the authenticated account');
  assert.equal(await evaluate('document.querySelectorAll(".menu-toggle").length'),0,'Desktop header must not duplicate the sidebar control');
  await evaluate('document.querySelector(".sidebar-toggle").click()');
  await waitFor(()=>evaluate('document.querySelector(".side-nav").classList.contains("rail")&&document.querySelector(".side-nav").getBoundingClientRect().width===64'),
    'Sidebar toggle did not collapse to the 64px icon rail');
  await waitFor(()=>evaluate(`new Promise(resolve=>requestAnimationFrame(()=>{const drawer=document.querySelector('.side-nav'),first=drawer.getBoundingClientRect();requestAnimationFrame(()=>{const last=drawer.getBoundingClientRect();resolve(Math.abs(first.left-last.left)<.25&&Math.abs(first.width-last.width)<.25&&!drawer.getAnimations({subtree:true}).some(animation=>animation.playState==='running'))})}))`),
    'Sidebar layout did not settle before measuring its navigation');
  const railLinks=await evaluate(`JSON.stringify([...document.querySelectorAll('.nav-item,.settings-gear')].map(el=>({
    label:el.getAttribute('aria-label'),selector:el.matches('.settings-gear')?'.settings-gear':'.nav-item'})))`);
  for(const trigger of JSON.parse(railLinks)){
    const before=await evaluate(`(()=>{const list=[...document.querySelectorAll(${JSON.stringify(trigger.selector)})];const el=list.find(x=>x.getAttribute('aria-label')===${JSON.stringify(trigger.label)});const nav=el.closest('.navigation'),viewport=nav.getBoundingClientRect(),r=el.getBoundingClientRect();if(r.top<viewport.top)nav.scrollTop-=viewport.top-r.top;else if(r.bottom>viewport.bottom)nav.scrollTop+=r.bottom-viewport.bottom;const settled=el.getBoundingClientRect();return{left:settled.left,right:settled.right,top:settled.top,bottom:settled.bottom,width:settled.width,height:settled.height,navScroll:nav.scrollTop}})()`);
    await send('Input.dispatchMouseEvent',{type:'mouseMoved',x:400,y:300,button:'none',buttons:0});
    await send('Input.dispatchMouseEvent',{type:'mouseMoved',x:before.left+before.width/2,y:before.top+before.height/2,button:'none',buttons:0});
    try {
      await waitFor(()=>evaluate(`(()=>{const els=[...document.querySelectorAll('.mat-mdc-tooltip.sidebar-tooltip .mdc-tooltip__surface')];return els.some(el=>el.textContent.trim()===${JSON.stringify(trigger.label)}&&getComputedStyle(el.parentElement).visibility!=='hidden')})()`),
        `Collapsed navigation tooltip did not show the exact label ${trigger.label}`);
    } catch(error) {
      const diagnostic=await evaluate(`(()=>{const el=[...document.querySelectorAll(${JSON.stringify(trigger.selector)})].find(x=>x.getAttribute('aria-label')===${JSON.stringify(trigger.label)}),nav=el.closest('.navigation'),r=el.getBoundingClientRect(),n=nav.getBoundingClientRect(),x=r.left+r.width/2,y=r.top+r.height/2;return{label:el.getAttribute('aria-label'),tooltip:el.getAttribute('mattooltip'),disabled:el.getAttribute('mattooltipdisabled'),hover:el.matches(':hover'),target:document.elementFromPoint(x,y)?.outerHTML?.slice(0,140),rect:r.toJSON(),nav:n.toJSON(),scrollTop:nav.scrollTop,scrollHeight:nav.scrollHeight,clientHeight:nav.clientHeight,width:innerWidth,height:innerHeight}})()`);
      throw new Error(`${String(error)}; collapsed navigation diagnostic: ${JSON.stringify(diagnostic)}`);
    }
    const tooltip=JSON.parse(await evaluate(`JSON.stringify((()=>{const el=[...document.querySelectorAll('.mat-mdc-tooltip.sidebar-tooltip .mdc-tooltip__surface')].find(el=>el.textContent.trim()===${JSON.stringify(trigger.label)}&&getComputedStyle(el.parentElement).visibility!=='hidden');const r=el.getBoundingClientRect();const p=getComputedStyle(el,'::before');return{left:r.left,right:r.right,top:r.top,bottom:r.bottom,font:getComputedStyle(el).fontSize,arrow:p.content}})())`));
    assert.ok(tooltip.left>=before.right-1&&tooltip.right>before.right,`Tooltip must float to the right of ${trigger.label}: ${JSON.stringify({before,tooltip})}`);
    assert.equal(tooltip.font,'12px',`Tooltip font should remain compact for ${trigger.label}`);
    assert.notEqual(tooltip.arrow,'none',`Tooltip arrow should be present for ${trigger.label}`);
    const after=await evaluate(`(()=>{const list=[...document.querySelectorAll(${JSON.stringify(trigger.selector)})];const el=list.find(x=>x.getAttribute('aria-label')===${JSON.stringify(trigger.label)}),r=el.getBoundingClientRect();return{left:r.left,right:r.right,top:r.top,bottom:r.bottom,width:r.width,height:r.height,navScroll:el.closest('.navigation').scrollTop}})()`);
    for(const key of ['left','right','top','bottom','width','height'])
      assert.ok(Math.abs(after[key]-before[key])<.5,`Tooltip shifted the ${trigger.label} navigation item (${key}): ${JSON.stringify({before,after})}`);
    assert.equal(after.navScroll,before.navScroll,`Tooltip changed the navigation scroll position for ${trigger.label}`);
  }
  await send('Input.dispatchMouseEvent',{type:'mouseMoved',x:400,y:300,button:'none',buttons:0});
  await waitFor(()=>evaluate('![...document.querySelectorAll(".mat-mdc-tooltip.sidebar-tooltip")].some(el=>getComputedStyle(el).visibility!=="hidden")'),'Sidebar tooltip did not hide on pointer leave');
  const sendTab=async(reverse=false)=>{
    const modifiers=reverse?8:0;
    await send('Input.dispatchKeyEvent',{type:'keyDown',key:'Tab',code:'Tab',windowsVirtualKeyCode:9,modifiers});
    await send('Input.dispatchKeyEvent',{type:'keyUp',key:'Tab',code:'Tab',windowsVirtualKeyCode:9,modifiers});
  };
  const focusByKeyboard=async(label,reverse=false)=>{
    for(let index=0;index<24;index++){
      if(await evaluate(`document.activeElement?.getAttribute('aria-label')===${JSON.stringify(label)}`)) return;
      await sendTab(reverse);
    }
    throw new Error(`Keyboard focus did not reach ${label}`);
  };
  await evaluate('document.activeElement.blur()');
  await focusByKeyboard('Dashboard');
  await waitFor(()=>evaluate(`[...document.querySelectorAll('.mat-mdc-tooltip.sidebar-tooltip .mdc-tooltip__surface')].some(el=>el.textContent.trim()==='Dashboard'&&getComputedStyle(el.parentElement).visibility!=='hidden')`),
    'Collapsed sidebar tooltip did not open on keyboard focus');
  await focusByKeyboard('Expandir menu',true);
  await waitFor(()=>evaluate('[...document.querySelectorAll(".mat-mdc-tooltip.sidebar-tooltip .mdc-tooltip__surface")].some(el=>el.textContent.trim()==="Expandir menu"&&getComputedStyle(el.parentElement).visibility!=="hidden")'),
    'Expand menu control tooltip did not open on keyboard focus');
  await evaluate('document.activeElement.blur()');
  await evaluate('window.ng.getComponent(document.querySelector("app-shell")).theme.setMode("dark")');
  await waitFor(()=>evaluate('document.documentElement.dataset.themeMode==="dark"'),'Dark palette did not apply to the collapsed sidebar');
  await focusByKeyboard('Dashboard');
  await waitFor(()=>evaluate(`[...document.querySelectorAll('.mat-mdc-tooltip.sidebar-tooltip .mdc-tooltip__surface')].some(el=>el.textContent.trim()==='Dashboard'&&getComputedStyle(el.parentElement).visibility!=='hidden')`),
    'Dark-mode navigation tooltip did not open');
  const darkSidebarTooltip=JSON.parse(await evaluate(`JSON.stringify((()=>{const el=[...document.querySelectorAll('.mat-mdc-tooltip.sidebar-tooltip .mdc-tooltip__surface')].find(el=>el.textContent.trim()==='Dashboard'&&getComputedStyle(el.parentElement).visibility!=='hidden');return{background:getComputedStyle(el).backgroundColor,color:getComputedStyle(el).color}})())`));
  assert.notEqual(darkSidebarTooltip.background,darkSidebarTooltip.color,'Dark-mode tooltip text must contrast with its surface');
  await capture('sidebar-collapsed-tooltip-dark');
  await evaluate('document.activeElement.blur();window.ng.getComponent(document.querySelector("app-shell")).theme.setMode("light")');
  await waitFor(()=>evaluate('document.documentElement.dataset.themeMode==="light"'),'Light palette did not restore after tooltip validation');
  await evaluate('document.querySelector(".sidebar-toggle").click()');
  await waitFor(()=>evaluate('!document.querySelector(".side-nav").classList.contains("rail")&&document.querySelector(".side-nav").getBoundingClientRect().width===264'),
    'Sidebar toggle did not expand to the original 264px maximum');
  await waitFor(()=>evaluate('![...document.querySelectorAll(".mat-mdc-tooltip.sidebar-tooltip")].some(el=>getComputedStyle(el).visibility!=="hidden")'),'Expanded navigation should not show redundant tooltips');
  const dragSidebar=async(target)=>{
    const start=JSON.parse(await evaluate(`JSON.stringify((()=>{const r=document.querySelector('.resize-handle').getBoundingClientRect();return{x:r.left+r.width/2,y:Math.max(20,Math.min(innerHeight-20,innerHeight/2))}})())`));
    await send('Input.dispatchMouseEvent',{type:'mouseMoved',x:start.x,y:start.y,button:'none',buttons:0});
    await send('Input.dispatchMouseEvent',{type:'mousePressed',x:start.x,y:start.y,button:'left',buttons:1});
    await send('Input.dispatchMouseEvent',{type:'mouseMoved',x:target,y:start.y,button:'left',buttons:1});
    await send('Input.dispatchMouseEvent',{type:'mouseReleased',x:target,y:start.y,button:'left',buttons:0});
    const expected=Math.max(64,Math.min(264,target));
    try {
      await waitFor(()=>evaluate(`Math.round(document.querySelector('.side-nav').getBoundingClientRect().width)===${expected}`),`Sidebar did not resize to clamped width ${expected}`);
    } catch(error) {
      const diagnostic=await evaluate(`(()=>{const handle=document.querySelector('.resize-handle'),drawer=document.querySelector('.side-nav'),shell=document.querySelector('.shell-container'),r=handle?.getBoundingClientRect();return{expected:${expected},width:drawer?.getBoundingClientRect().width,handle:r?.toJSON(),start:${JSON.stringify(start)},hit:document.elementFromPoint(${start.x},${start.y})?.outerHTML?.slice(0,180),windowScrollY:window.scrollY,containerScrollTop:shell?.scrollTop,pointer:window.ng?.getComponent(document.querySelector('app-shell'))?.resizingPointerId,mobile:window.ng?.getComponent(document.querySelector('app-shell'))?.mobile(),rail:drawer?.classList.contains('rail'),route:location.pathname}})()`);
      throw new Error(`${String(error)}; sidebar resize diagnostic: ${JSON.stringify(diagnostic)}`);
    }
    return await evaluate('Math.round(document.querySelector(".side-nav").getBoundingClientRect().width)');
  };
  const iconPositions=[];
  const labelWidths=[];
  for(const width of [64,96,140,200,264]){
    await dragSidebar(width);
    const geometry=JSON.parse(await evaluate(`JSON.stringify((()=>{const icon=document.querySelector('.nav-item[href="/dashboard"] .nav-icon'),label=document.querySelector('.nav-item[href="/papeis"] .nav-label'),gear=document.querySelector('.settings-gear svg');return{icon:icon.getBoundingClientRect().left,gear:gear.getBoundingClientRect().left,labelWidth:getComputedStyle(label).display==='none'?0:label.getBoundingClientRect().width}})())`));
    iconPositions.push(geometry.icon);
    labelWidths.push(geometry.labelWidth);
    if(width===64) assert.equal(await evaluate(`getComputedStyle(document.querySelector('.sidebar-toggle')).display!=='none'`),true,'Sidebar toggle remains visible at minimum width');
  }
  assert.ok(Math.max(...iconPositions)-Math.min(...iconPositions)<=1,`Navigation icons and settings gear must remain fixed while resizing: ${JSON.stringify(iconPositions)}`);
  assert.ok(labelWidths[0]===0&&labelWidths[1]<labelWidths[2]&&labelWidths[2]<labelWidths[3]&&labelWidths[3]<labelWidths[4],`Navigation labels should reveal progressively with sidebar width: ${JSON.stringify(labelWidths)}`);
  await dragSidebar(264);
  assert.equal(await dragSidebar(180),180,'Sidebar must support an intermediate width');
  assert.equal(await evaluate(`localStorage.getItem('licitahub.preference.${sidebarAccount}.sidebar-width')`),'180','Sidebar width must persist per account');
  assert.equal(await dragSidebar(240),240,'Sidebar must retain labels at a wider intermediate width');
  const clippedLabels=JSON.parse(await evaluate(`JSON.stringify([...document.querySelectorAll('.nav-label')].filter(el=>el.scrollWidth>el.clientWidth).map(el=>el.textContent.trim()))`));
  assert.deepEqual(clippedLabels,[],'Navigation labels must remain fully readable when the sidebar is wide enough to show them');
  await dragSidebar(180);
  await reloadPage();
  await waitFor(()=>evaluate('Math.round(document.querySelector(".side-nav").getBoundingClientRect().width)===180'),'Sidebar width did not persist after reload');
  assert.equal(await dragSidebar(20),64,'Sidebar must enforce its 64px minimum');
  assert.equal(await dragSidebar(500),264,'Sidebar must enforce its exact 264px maximum');
  assert.equal(await evaluate('document.querySelector(".topbar-context").textContent.trim()'),'Dashboard','Sidebar controls must preserve the page title');
  await capture('sidebar-resize-expanded');
  if (process.env.BROWSER_SMOKE_AGENDA_ONLY === '1') {
    await navigate('/agenda');
    await waitFor(() => evaluate('location.pathname === "/agenda" && !!document.querySelector(".agenda-page h1#agenda-title")'),
      'Isolated agenda route did not finish rendering');
    await capture('agenda-isolated');
    await clickButton('＋ Nova tarefa');
    await waitFor(() => evaluate('!!document.querySelector(".task-dialog [name=title]")'), 'Isolated agenda task form did not render');
    await setNamed('title', 'QA Agenda isolated task');
    await setNamed('dueOn', new Date(Date.now() + 3 * 24 * 60 * 60 * 1000).toISOString().slice(0, 10));
    await clickButton('＋ Adicionar subtarefa');
    await setNamed('subTitle0', 'Isolated subtask');
    assert.equal(await evaluate('location.pathname'), '/agenda', 'Agenda route changed while editing a task');
    await capture('agenda-isolated-task-form');
    await clickButton('Salvar tarefa');
    await text('Tarefa criada.');
    await text('QA Agenda isolated task');
    assert.ok(relevantResponses.some(item => item.path?.endsWith('/agenda/tasks') && item.status === 201),
      'Agenda task POST was not accepted');
    console.log('Isolated agenda journey passed: route remained stable, form rendered, and task persisted.');
    process.exit(0);
  }
  await navigate('/configuracoes');
  await text('Configurações');
  await waitFor(() => evaluate('document.querySelector(".settings-gear") !== null'), 'Settings gear is missing from sidebar');
  const gearLayout = JSON.parse(await evaluate(`JSON.stringify((()=>{const nav=document.querySelector('.navigation');const gear=nav?.querySelector('.settings-gear');const lastItem=nav?.querySelectorAll('.nav-item');const previous=lastItem?.[lastItem.length-1];const a=previous?.getBoundingClientRect(),b=gear?.getBoundingClientRect();return{single:document.querySelectorAll('.settings-gear').length===1,lastChild:nav?.lastElementChild===gear,inNavigation:gear?.parentElement===nav,hasOldFooter:!!document.querySelector('.sidebar-bottom'),configuredGap:getComputedStyle(nav).rowGap,measuredGap:a&&b?b.top-a.bottom:null,gearHeight:b?.height,previousHeight:a?.height};})())`));
  assert.equal(gearLayout.single, true, 'Only one settings gear is present');
  assert.equal(gearLayout.lastChild, true, 'Settings gear is the final navigation item');
  assert.equal(gearLayout.inNavigation, true, 'Settings gear belongs to the main navigation');
  assert.equal(gearLayout.hasOldFooter, false, 'The old bottom-pinned settings container is absent');
  assert.equal(gearLayout.configuredGap, '4px', 'Settings gear uses the navigation item spacing');
  assert.ok(Math.abs(gearLayout.measuredGap - 4) <= 1, `Measured gear spacing differs from navigation gap: ${JSON.stringify(gearLayout)}`);
  assert.equal(gearLayout.gearHeight, gearLayout.previousHeight, 'Settings gear matches the adjacent item height');
  assert.equal(await evaluate(`document.querySelector('.profile-button')?.closest('mat-toolbar')?.querySelector('a[href="/configuracoes"]') === null`), true,
    'Settings should not have a duplicate profile-menu shortcut');
  await navigate('/oportunidades');
  await text('Oportunidades');
  const scrollIsolation = JSON.parse(await evaluate(`JSON.stringify((()=>{
    const content=document.querySelector('mat-sidenav-content');const nav=document.querySelector('.navigation');
    const gear=document.querySelector('.settings-gear');const navScroll=nav.scrollTop;const gearTop=gear.getBoundingClientRect().top;
    const max=Math.max(0,content.scrollHeight-content.clientHeight);content.scrollTop=Math.min(240,max);
    return{max,contentScroll:content.scrollTop,windowScroll:window.scrollY,navScrollBefore:navScroll,navScrollAfter:nav.scrollTop,
      gearTopBefore:gearTop,gearTopAfter:gear.getBoundingClientRect().top,contentOverflow:getComputedStyle(content).overflowY};
  })())`));
  assert.ok(scrollIsolation.max>0&&scrollIsolation.contentScroll>0,`Kanban main content must own vertical scroll: ${JSON.stringify(scrollIsolation)}`);
  assert.equal(scrollIsolation.windowScroll,0,'Scrolling the Kanban must not scroll the document');
  assert.equal(scrollIsolation.navScrollAfter,scrollIsolation.navScrollBefore,'Scrolling Kanban content must not scroll navigation');
  assert.equal(scrollIsolation.gearTopAfter,scrollIsolation.gearTopBefore,'Scrolling Kanban content must not move the settings gear');
  await send('Emulation.setDeviceMetricsOverride',{width:390,height:600,deviceScaleFactor:1,mobile:true});
  await waitFor(()=>evaluate('innerWidth===390&&document.querySelector(".menu-toggle")?.getAttribute("aria-label")==="Abrir menu"'),'Short mobile layout did not settle');
  await evaluate('document.querySelector(".menu-toggle").click()');
  await waitFor(()=>evaluate('document.querySelector(".menu-toggle").getAttribute("aria-expanded")==="true"'),'Short mobile navigation did not open');
  const navEnd = JSON.parse(await evaluate(`JSON.stringify((()=>{const nav=document.querySelector('.navigation');const gear=document.querySelector('.settings-gear');
    nav.scrollTop=nav.scrollHeight;const n=nav.getBoundingClientRect(),g=gear.getBoundingClientRect();return{scrollHeight:nav.scrollHeight,clientHeight:nav.clientHeight,
      scrollTop:nav.scrollTop,bottomGap:n.bottom-g.bottom,gearLast:nav.lastElementChild===gear};})())`));
  assert.ok(navEnd.scrollHeight>navEnd.clientHeight&&navEnd.scrollTop>0,'Sidebar should own scrolling only when its items exceed the available height');
  assert.ok(navEnd.bottomGap>=10&&navEnd.bottomGap<=14,`Sidebar scroll should end after the gear with normal 12px padding: ${JSON.stringify(navEnd)}`);
  assert.equal(navEnd.gearLast,true,'Settings gear remains the final item in the scrollable navigation');
  await evaluate('document.querySelector(".menu-toggle").click()');
  await send('Emulation.clearDeviceMetricsOverride');
  await navigate('/configuracoes');
  await text('Configurações');
  await capture('settings-light');
  for (const width of [360,390,768,1024,1440,1920]) {
    await send('Emulation.setDeviceMetricsOverride',{width,height:920,deviceScaleFactor:1,mobile:width<=760});
    assert.ok(await evaluate('document.documentElement.scrollWidth<=innerWidth'),`Settings page overflows at ${width}px`);
    if(width===390) await capture('settings-mobile-390');
  }
  await send('Emulation.clearDeviceMetricsOverride');
  const accountId = await evaluate('window.ng?.getComponent(document.querySelector("app-shell"))?.theme.profile()?.id');
  assert.match(accountId, /^[0-9a-f-]{36}$/i);
  for (const mode of ['dark','system','light']) {
    await evaluate(`document.querySelector('input[name="theme"][value="${mode}"]').click()`);
    await waitFor(() => evaluate(`document.documentElement.dataset.themeMode === '${mode}'`), `Theme ${mode} did not apply`);
    assert.equal(await evaluate(`localStorage.getItem('licitahub.preference.${accountId}.theme')`), mode,
      `Theme ${mode} was not persisted for the active account`);
    await capture(`settings-${mode}`);
    if(mode==='system') {
      await send('Emulation.setEmulatedMedia',{features:[{name:'prefers-color-scheme',value:'dark'}]});
      await waitFor(()=>evaluate('document.documentElement.dataset.systemDark === "true"'),'Automatic theme did not react to the dark system preference');
      await capture('settings-system-dark');
      await send('Emulation.setEmulatedMedia',{features:[{name:'prefers-color-scheme',value:'light'}]});
      await waitFor(()=>evaluate('document.documentElement.dataset.systemDark === "false"'),'Automatic theme did not react to the light system preference');
    }
  }
  await evaluate('document.querySelector(\'input[name="theme"][value="dark"]\').click()');
  await reloadPage();
  await waitFor(() => evaluate('document.documentElement.dataset.themeMode === "dark" && !!document.querySelector(".settings-page")'),
    'Dark preference did not restore after a full page reload');
  await capture('settings-dark-after-reload');
  await evaluate('document.querySelector(\'input[name="theme"][value="light"]\').click()');
  await waitFor(() => evaluate('document.documentElement.dataset.themeMode === "light"'), 'Light theme could not be restored');
  assert.equal(await evaluate('!!document.querySelector(".settings-gear")'), true);
  await navigate('/dashboard');
  await waitFor(() => evaluate('!!document.querySelector(".notification-button")'), 'Shell did not return after settings theme test');
  await navigate('/monitoramento');
  await text('Comece criando um perfil');
  await clickButton('Criar perfil');
  await setNamed('profileName','QA Monitoramento Browser');
  await setNamed('required','software');
  await evaluate(`(async()=>{const checkbox=document.querySelector('mat-checkbox[name="notifyEmail"]');
    const input=checkbox.querySelector('input[type="checkbox"]');if(!input)throw new Error('email preference checkbox input missing');
    if(!input.checked)input.click();await new Promise(resolve=>setTimeout(resolve,50));
    if(!input.checked)throw new Error('e-mail preference did not become enabled');})()`);
  await clickButton('Salvar perfil');
  await text('Perfil criado.');
  const workspaceId=await evaluate('sessionStorage.getItem("licitahub.active-workspace")');
  let fixtureVisible=false;
  for(let attempt=0;attempt<40&&!fixtureVisible;attempt++){
    await evaluate('window.ng?.getComponent(document.querySelector("app-monitoring-page"))?.loadMatches()');
    fixtureVisible=await evaluate('document.body.textContent.includes("Fixture sintético local para teste de monitoramento de software")');
    if(!fixtureVisible)await new Promise(resolve=>setTimeout(resolve,500));
  }
  assert.ok(fixtureVisible,'Monitoring worker did not create the expected match from the isolated fixture; responses: '+JSON.stringify(relevantResponses.filter(item=>item.path?.includes('/monitoring/'))));
  await waitFor(async()=>{
    const payload=await (await fetch(mail+'/api/v1/messages')).json();
    return payload.messages?.some(item=>item.Subject?.includes('Nova licitação compatível')
      && item.To?.some(to=>to.Address?.toLowerCase()===email.toLowerCase()));
  },'Monitoring e-mail was not delivered to the local Mailpit fixture');
  await navigate('/monitoramento');
  await text('Fixture sintético local para teste de monitoramento de software');
  await clickButton('Ver detalhes e pontuação');
  await text('Todos os termos obrigatórios foram encontrados');
  await capture('monitoring');
  await clickButton('Favoritar');
  await text('Remover favorito');
  await clickButton('Descartar');
  await text('Restaurar');
  await clickButton('Restaurar');
  await text('Descartar');
  await evaluate('window.confirm=()=>true');
  await clickButton('Editar');
  await setNamed('profileName','QA Monitoramento Atualizado');
  await clickButton('Salvar perfil');
  await text('QA Monitoramento Atualizado');
  await clickButton('Pausar');
  await text('Pausado');
  await clickButton('Ativar');
  await text('Ativo');
  await clickButton('Duplicar');
  await text('QA Monitoramento Atualizado (cópia)');
  await evaluate(`(() => { const card=[...document.querySelectorAll('.profile-card')].find(item=>item.textContent.includes('(cópia)')); card.querySelector('.delete-action').click(); })()`);
  await waitFor(async()=>evaluate(`!document.body.textContent.includes('QA Monitoramento Atualizado (cópia)')`),'Duplicated profile was not deleted');
  await navigate('/dashboard');
  await reloadPage();
  await waitFor(() => evaluate('!!document.querySelector(".notification-button")'), 'Notification button did not render');
  await evaluate('document.querySelector(".notification-button").click()');
  await text('Nova licitação compatível');
  const notificationEndpoints=['/monitoring/notifications','/opportunities/notifications','/documents/notifications','/contracts/notifications','/agenda/notifications'];
  const notificationCounts=new Map(notificationEndpoints.map(endpoint=>[endpoint,relevantResponses.filter(item=>item.path?.endsWith(endpoint)).length]));
  await clickButton('Nova licitação compatível');
  await waitFor(()=>notificationEndpoints.every(endpoint=>relevantResponses.filter(item=>item.path?.endsWith(endpoint)).length>(notificationCounts.get(endpoint)??0)),
    'Notification action did not finish its read-and-refresh requests');
  await waitFor(()=>evaluate('location.pathname==="/monitoramento"'),'Notification action did not finish its route transition');
  await navigate('/monitoramento');
  await text('QA Monitoramento Atualizado');
  await simulation.personal();
  await navigate('/agenda');
  await waitFor(()=>evaluate('location.pathname==="/agenda" && !!document.querySelector(".agenda-page")'),'Agenda route did not render');
  await text('Agenda e tarefas');
  await clickButton('＋ Nova tarefa');
  await waitFor(()=>evaluate('!!document.querySelector(".task-dialog [name=title]")'),'New task dialog did not render');
  await setNamed('title','QA Agenda browser task');
  await capture('agenda-task-form');
  await setNamed('dueOn',new Date(Date.now()+3*24*60*60*1000).toISOString().slice(0,10));
  await clickButton('＋ Adicionar subtarefa');
  await setNamed('subTitle0','Preparar documentação');
  assert.equal(await evaluate("window.ng?.getOwningComponent(document.querySelector('[name=subTitle0]'))?.form.subtasks[0]?.title"),'Preparar documentação','Agenda subtask was not bound to the form model');
  await clickButton('Salvar tarefa');
  await text('Tarefa criada.');
  await waitFor(()=>relevantResponses.some(item=>item.path?.endsWith('/agenda/tasks')&&item.body?.items?.some(task=>task.title==='QA Agenda browser task')),'Agenda task response missing');
  assert.equal(relevantResponses.findLast(item=>item.path?.endsWith('/agenda/tasks')&&item.body?.items?.some(task=>task.title==='QA Agenda browser task'))?.body.items.find(task=>task.title==='QA Agenda browser task')?.subtasks?.[0]?.title,'Preparar documentação','Agenda API did not return persisted subtask');
  await text('QA Agenda browser task');
  await text('0/1 subtarefas');
  await clickButton('Editar');
  await setNamed('title','QA Agenda browser task edited');
  await selectMaterialOption('Recorrência','Mensal');
  assert.equal(await evaluate("window.ng?.getOwningComponent(document.querySelector('[name=recurrence]'))?.form.recurrence"),'MONTHLY','Agenda recurrence was not bound to the form model');
  await clickButton('Salvar tarefa');
  await text('Tarefa atualizada.');
  await text('QA Agenda browser task edited');
  await clickButton('Concluir');
  await text('Tarefa concluída.');
  await text('Concluída');
  await clickButton('Reabrir');
  await text('Tarefa reaberta.');
  await clickButton('Duplicar');
  await text('Tarefa duplicada como pendente.');
  await text('QA Agenda browser task edited (cópia)');
  await clickButton('Arquivar');
  await text('Tarefa arquivada.');
  await clickButton('Ver arquivadas');
  await text('QA Agenda browser task edited (cópia)');
  await clickButton('Restaurar');
  await text('Tarefa restaurada.');
  await clickButton('Ver ativas');
  await clickButton('Lista');
  await text('QA Agenda browser task edited');
  const periodBefore=await evaluate('document.querySelector(".period-controls strong")?.textContent');
  await evaluate('document.querySelector("[aria-label=\\"Próximo período\\"]")?.click()');
  await waitFor(()=>evaluate('document.querySelector(".period-controls strong")?.textContent!=='+JSON.stringify(periodBefore)),'Agenda did not navigate to next period');
  await evaluate('document.querySelector("[aria-label=\\"Período anterior\\"]")?.click()');
  await waitFor(()=>evaluate('document.querySelector(".period-controls strong")?.textContent==='+JSON.stringify(periodBefore)),'Agenda did not return to previous period');
  await selectMaterialOption('Módulo da agenda','Tarefas');
  await waitFor(()=>evaluate('!!document.querySelector(".event-list")'),'Agenda list view did not render');
  await capture('agenda');
  await navigate('/oportunidades');
  await text('Oportunidades');
  await clickButton('＋ Nova oportunidade');
  await setNamed('title','QA Kanban browser opportunity');
  await setNamed('contractingAuthority','Órgão ilustrativo');
  await setNamed('description','Registro local para homologação do quadro comercial.');
  await setNamed('estimatedValue','12500.50');
  await setNamed('proposedValue','11999.90');
  await selectMaterialOption('Prioridade','Alta');
  await setNamed('labels','browser, homologação');
  await setNamed('notes','Observação de teste');
  await clickButton('Salvar oportunidade');
  await text('QA Kanban browser opportunity');
  await text('Valor pretendido');
  await text('Observação de teste');
  await waitFor(() => createdOpportunityId, 'Opportunity creation response did not contain its identifier');
  await navigate('/propostas?opportunity='+createdOpportunityId);
  await text('Dados da oportunidade carregados. Revise a proposta antes de salvar.');
  await text('Nova proposta');
  await setNamed('title','QA Proposta comercial browser');
  await setNamed('proponentName','Proponente individual de teste');
  await setNamed('objectDescription','Proposta interna ligada à oportunidade sintética de homologação.');
  await setNamed('description0','Item de homologação');
  await setNamed('unit0','unidade');
  await setNamed('quantity0','2');
  await setNamed('unitCost0','10.25');
  await setNamed('unitPrice0','22.50');
  await setNamed('discount0','5');
  await setNamed('internalNotes','SEGREDO_INTERNO_BROWSER_NAO_EXPORTAR');
  await clickButton('Salvar rascunho');
  await text('Proposta salva. Os valores financeiros foram recalculados pelo servidor.');
  await text('QA Proposta comercial browser');
  await capture('proposals');
  await text('Rascunho');
  await text('SIMULAÇÃO');
  await send('Browser.setDownloadBehavior',{behavior:'allow',downloadPath:directory});
  await clickButton('Exportar PDF');
  const proposalPdf=await waitFor(async()=>{
    const files=(await readdir(directory)).filter(name=>/^proposta-.*\.pdf$/.test(name));
    for(const name of files){const bytes=await readFile(directory+'/'+name);if(bytes.subarray(0,5).toString()==='%PDF-')return directory+'/'+name;}
  },'Commercial proposal PDF was not downloaded');
  assert.ok(proposalPdf,'Expected proposal PDF in Chrome download directory');
  await text('Versões');
  await navigate('/contratos');
  await text('Nenhum contrato encontrado');
  await clickButton('Novo contrato');
  await text('SIMULADO');
  await setNamed('contractNumber','QA-CTR-031');
  await setNamed('contractorName','Contratada individual de homologação');
  await setNamed('authority','Órgão fictício da homologação');
  await setNamed('objectDescription','Contrato simulado para validação do módulo.');
  await setNamed('originalAmount','1000.00');
  await setNamed('currentAmount','1000.00');
  await setNamed('itemDescription0','Item de teste');
  await setNamed('itemUnit0','caixa');
  await setNamed('itemQuantity0','10');
  await setNamed('itemValue0','100.00');
  await clickButton('Salvar contrato');
  await text('Contrato salvo.');
  await text('QA-CTR-031');
  await text('SIMULADO');
  await waitFor(()=>evaluate('!!document.querySelector(".contract-detail")'),
    'Contract detail did not open after save; safe UI diagnostics: '+await evaluate('JSON.stringify({path:location.pathname,alerts:[...document.querySelectorAll("[role=alert]")].map(x=>x.textContent.trim()),contracts:document.body.textContent.includes("Contrato salvo"),detail:!!document.querySelector(".contract-detail"),api:performance.getEntriesByType("resource").filter(e=>e.name.includes("/contracts")).map(e=>({path:new URL(e.name).pathname,status:e.responseStatus}))})'));
  await waitFor(()=>createdContractId,'Contract creation response did not contain its identifier');
  await setNamed('deliveryDescription','Entrega parcial homologada');
  await setNamed('deliveryUnit','caixa');
  await setNamed('plannedQuantity','10');
  await setNamed('executedQuantity','3');
  const deliveryModel=await evaluate(`JSON.stringify(window.ng?.getComponent(document.querySelector('app-contracts-page'))?.delivery||null)`);
  if (!deliveryModel || !deliveryModel.includes('Entrega parcial homologada')) {
    const fieldState=await evaluate(`JSON.stringify((()=>{const e=document.querySelector('[name="deliveryDescription"]');return{value:e?.value,directives:window.ng?.getDirectives(e)?.map(d=>({name:d.constructor.name,model:d.model,viewModel:d.viewModel}))};})())`);
    throw new Error('Angular ngModel did not receive browser input: '+String(deliveryModel)+' field='+String(fieldState));
  }
  await evaluate(`(() => {const page=window.ng?.getComponent(document.querySelector('app-contracts-page'));
    if(!page?.selected()||!page.delivery||!${JSON.stringify(createdContractItemId)})throw new Error('Contract delivery UI state unavailable');
    page.delivery.itemId=${JSON.stringify(createdContractItemId)};})()`);
  await clickButton('Registrar entrega');
  await text('Entrega parcial homologada');
  await text('3 / 10 caixa · 30%');
  await clickButton('Atualizar execução');
  await setNamed('executedQuantity','4');
  await clickButton('Salvar execução');
  await text('Execução física atualizada.');
  await text('4 / 10 caixa · 40%');
  await setNamed('financialAmount','800');
  await setNamed('financialRef','NF-HOMOLOGACAO-031A');
  await clickButton('Registrar lançamento');
  await text('NF-HOMOLOGACAO-031A');
  await selectMaterialOption('Tipo de lançamento','Recebimento');
  await setNamed('financialAmount','200');
  await setNamed('financialRef','PAG-HOMOLOGACAO-031A');
  await clickButton('Registrar lançamento');
  await text('PAG-HOMOLOGACAO-031A');
  await selectMaterialOption('Tipo de lançamento','Estorno ou correção');
  await setNamed('financialAmount','100');
  await selectMaterialOption('Lançamento a estornar','NF-HOMOLOGACAO-031A',false);
  await clickButton('Registrar lançamento');
  await text('Estorno registrado no histórico.');
  await setNamed('amendmentReason','Prorrogação de homologação');
  await setNamed('amendmentRef','TA-HOMOLOGACAO-031A');
  await setNamed('amendmentAmount','1200');
  await setNamed('amendmentStart','2026-12-06');
  await setNamed('amendmentEnd','2027-12-06');
  await setNamed('confirmAmendment','true');
  await clickButton('Registrar alteração');
  await text('Prorrogação de homologação');
  await text('1.200,00');
  await setNamed('obligationTitle','Conferir entrega da homologação');
  await setNamed('obligationDescription','Verificação interna após entrega parcial.');
  await clickButton('Adicionar obrigação');
  await text('Conferir entrega da homologação');
  await clickButton('Concluir obrigação');
  await text('Obrigação concluída.');
  await text('COMPLETED');
  await navigate('/contratos');
  await waitFor(()=>evaluate('!!document.querySelector(".table-wrap")'),'Contract list did not reload');
  await clickButton('QA-CTR-031');
  await waitFor(()=>evaluate('!!document.querySelector(".contract-detail")'),'Contract did not reopen after navigation');
  await text('4 / 10 caixa · 40%');
  await text('NF-HOMOLOGACAO-031A');
  await text('PAG-HOMOLOGACAO-031A');
  await text('Prorrogação de homologação');
  await text('Conferir entrega da homologação');
  await capture('contracts');
  await navigate('/documentos?opportunityId='+createdOpportunityId);
  await text('Centralize arquivos privados');
  await text('Checklist da oportunidade');
  await capture('documents');
  await clickButton('＋ Checklist por categorias');
  await text('Checklist de referência criado.');
  await text('Habilitação jurídica');
  const documentTitle='QA Document browser upload';
  const expiresOn=new Date(Date.now()+2*24*60*60*1000).toISOString().slice(0,10);
  const documentFile=directory+'/qa-document.pdf';
  const versionFile=directory+'/qa-document-v2.pdf';
  await writeFile(documentFile,Buffer.from('%PDF-1.4\nLicitaHub browser fixture version one\n%%EOF\n'));
  await writeFile(versionFile,Buffer.from('%PDF-1.4\nLicitaHub browser fixture version two\n%%EOF\n'));
  await clickButton('＋ Adicionar documento');
  await setNamed('title',documentTitle);
  await selectMaterialOption('Categoria','Regularidade fiscal, social e trabalhista');
  await setNamed('expiresOn',expiresOn);
  await setUpload('.document-form input[type="file"]',documentFile);
  await clickButton('Enviar documento');
  await text(documentTitle);
  await text('Próximo do vencimento');
  await evaluate(`document.querySelector('.link-button')?.click()`);
  await text('O LicitaHub não possui mecanismo antivírus ativo');
  await text('Não verificado');
  await send('Browser.setDownloadBehavior',{behavior:'allow',downloadPath:directory});
  await clickButton('Baixar versão atual');
  await waitFor(async()=>{try{return (await readFile(directory+'/qa-document.pdf')).toString().startsWith('%PDF-1.4');}catch{return false;}},'Authorized document download was not saved by Chrome');
  await setUpload('.version-input input[type="file"]',versionFile);
  await clickButton('Adicionar versão');
  await text('Nova versão enviada.');
  await text('Versão 2');
  await selectMaterialOption('Documento',documentTitle+' · Próximo do vencimento');
  await evaluate(`document.querySelectorAll('.requirement-row mat-select')[1]?.click()`);
  await waitFor(()=>evaluate(`document.querySelectorAll('.requirement-row mat-select')[1]?.getAttribute('aria-expanded')==='true'`),
    'Checklist requirement status did not open');
  await evaluate(`([...document.querySelectorAll('mat-option,[role="option"]')].find(el=>el.textContent.trim()==='Anexado'))?.click()`);
  await evaluate(`document.querySelector('.requirement-row button')?.click()`);
  await text('Acompanhamento atualizado.');
  await text('Anexado');
  await text(documentTitle);
  await navigate('/contratos');
  await waitFor(()=>evaluate('!!document.querySelector(".table-wrap")'),'Contracts did not render for document linking');
  await clickButton('QA-CTR-031');
  await waitFor(()=>evaluate('!!document.querySelector(".contract-detail")'),'Contract detail did not open for document linking');
  await selectNamedMaterialOption('linkDocument',documentTitle);
  await clickButton('Vincular arquivo');
  await text('Documento vinculado sem duplicar o arquivo.');
  await text(documentTitle);
  await reloadPage();
  await text('Contratos');
  await waitFor(()=>evaluate('!!document.querySelector(".table-wrap")'),'Contracts did not load after browser reload');
  await clickButton('QA-CTR-031');
  await waitFor(()=>evaluate('!!document.querySelector(".contract-detail")'),'Contract detail did not reopen after browser reload');
  await text('4 / 10 caixa · 40%');
  await text('NF-HOMOLOGACAO-031A');
  await text('PAG-HOMOLOGACAO-031A');
  await text('Prorrogação de homologação');
  await text('Conferir entrega da homologação');
  await text(documentTitle);
  await navigate('/oportunidades/'+createdOpportunityId);
  await text('QA Kanban browser opportunity');
  await waitFor(()=>evaluate('[...document.querySelectorAll("button")].some(button=>button.textContent.includes("Editar"))'),'Opportunity detail did not finish loading');
  await clickButton('Editar');
  await setNamed('title','QA Kanban browser opportunity edited');
  await selectMaterialOption('Prioridade','Urgente');
  await setNamed('labels','browser, editada');
  await clickButton('Salvar oportunidade');
  await text('QA Kanban browser opportunity edited');
  await text('Urgente');
  await text('editada');
  await navigate('/oportunidades');
  await waitFor(()=>evaluate('!!document.querySelector(".opportunity-card")'),'Opportunity card did not render in Kanban');
  await capture('opportunities-kanban-before-drag');
  const kanbanBeforeResize=JSON.parse(await evaluate(`JSON.stringify((()=>{const card=[...document.querySelectorAll('.opportunity-card')].find(el=>el.textContent.includes('QA Kanban browser opportunity edited'));return{count:document.querySelectorAll('.opportunity-card').length,column:card?.closest('[id]')?.id,dragging:document.querySelectorAll('.cdk-drag-dragging').length}})())`));
  assert.equal(await dragSidebar(180),180,'Sidebar resizing must work while the Kanban is active');
  const kanbanAfterResize=JSON.parse(await evaluate(`JSON.stringify((()=>{const card=[...document.querySelectorAll('.opportunity-card')].find(el=>el.textContent.includes('QA Kanban browser opportunity edited'));return{count:document.querySelectorAll('.opportunity-card').length,column:card?.closest('[id]')?.id,dragging:document.querySelectorAll('.cdk-drag-dragging').length}})())`));
  assert.deepEqual(kanbanAfterResize,kanbanBeforeResize,'Resizing the sidebar must not start a card drag or move Kanban cards between stages');
  await dragSidebar(264);
  await evaluate(`[...document.querySelectorAll('.opportunity-card')].find(card=>card.textContent.includes('QA Kanban browser opportunity edited')).querySelector('.card-title').click()`);
  await text('QA Kanban browser opportunity edited');
  await selectMaterialOption('Nova etapa','Em análise');
  await clickButton('Salvar etapa');
  await text('Oportunidade movida para Em análise.');
  await text('Mudança de etapa');
  await navigate('/oportunidades');
  await waitFor(()=>evaluate(`[...document.querySelectorAll('#ANALYSIS .opportunity-card')].some(card=>card.textContent.includes('QA Kanban browser opportunity edited'))`),
    'Accessible stage change did not persist in the Kanban board');
  await evaluate(`[...document.querySelectorAll('.opportunity-card')].find(card=>card.textContent.includes('QA Kanban browser opportunity edited')).querySelector('.card-title').click()`);
  await text('QA Kanban browser opportunity edited');
  await selectMaterialOption('Nova etapa','Descartada');
  await clickButton('Salvar etapa');
  await text('Informe uma justificativa válida');
  await text('QA Kanban browser opportunity edited');
  await evaluate(`(() => {const field=[...document.querySelectorAll('mat-form-field')].find(el=>el.textContent.includes('Justificativa'));field.querySelector('input').value='Decisão interna de homologação';field.querySelector('input').dispatchEvent(new Event('input',{bubbles:true}));})()`);
  await clickButton('Salvar etapa');
  await text('Descartada');
  await text('Mudança de etapa');
  await selectMaterialOption('Nova etapa','Em análise');
  await evaluate(`(() => {const field=[...document.querySelectorAll('mat-form-field')].find(el=>el.textContent.includes('Justificativa'));field.querySelector('input').value='Retomada do acompanhamento para teste';field.querySelector('input').dispatchEvent(new Event('input',{bubbles:true}));})()`);
  await clickButton('Reabrir oportunidade');
  await text('Oportunidade reaberta.');
  await text('Reabertura');
  await evaluate('window.confirm=()=>true');
  await clickButton('Arquivar');
  await text('Oportunidade arquivada.');
  await clickButton('Incluir arquivadas');
  await waitFor(()=>evaluate(`[...document.querySelectorAll('.opportunity-card')].some(card=>card.textContent.includes('QA Kanban browser opportunity edited'))`),'Archived opportunity was not shown');
  await evaluate(`(() => {const card=[...document.querySelectorAll('.opportunity-card')].find(el=>el.textContent.includes('QA Kanban browser opportunity edited'));const restore=[...card.querySelectorAll('button')].find(button=>button.textContent.trim()==='Restaurar');if(!restore)throw new Error('Restore action unavailable');restore.click();})()`);
  await text('Oportunidade restaurada.');
  await clickButton('Ocultar arquivadas');
  await clickButton('Tabela');
  await waitFor(()=>evaluate('!!document.querySelector(".table-wrap")'),'Opportunity table view did not render');
  await setNamed('search','QA Kanban browser opportunity edited');
  await clickButton('Pesquisar');
  await text('QA Kanban browser opportunity edited');
  await text('12.500,50');
  await text('11.999,90');
  assert.ok(await evaluate(`!document.body.textContent.includes('Fixture sintético local')`), 'Synthetic procurement fixture must not be presented as PNCP sourced opportunity here');
  const opportunityMobile=await evaluate(`(() => {const root=document.querySelector('.opportunities-page');return {width:innerWidth,scroll:document.documentElement.scrollWidth,root:root?.getBoundingClientRect().width};})()`);
  assert.ok(opportunityMobile.scroll<=opportunityMobile.width,'Opportunities page overflows its desktop viewport');
  await capture('opportunities');
  await simulation.procurement();
  await navigate('/onboarding');
  await text('Como deseja continuar?');
  await text('Acessar demonstração');
  const backHref=await evaluate('document.querySelector(".onboarding-header .back")?.getAttribute("href")');
  assert.equal(backHref,'/dashboard','Onboarding return action must retain its dashboard destination');
  const backTop=await evaluate('document.querySelector(".onboarding-header").getBoundingClientRect().top');
  await evaluate('window.scrollTo(0,document.documentElement.scrollHeight)');
  const stickyTop=await evaluate('document.querySelector(".onboarding-header").getBoundingClientRect().top');
  assert.ok(Math.abs(stickyTop)<=1 && Math.abs(backTop)<=1,'Onboarding return arrow must remain in sticky header while scrolling');
  await capture('onboarding-scrolled-back-arrow');
  await evaluate('window.scrollTo(0,0)');
  const cardGeometry = await evaluate(`[...document.querySelectorAll('.options mat-card')].map(card => ({
    top: Math.round(card.getBoundingClientRect().top),
    bottom: Math.round(card.querySelector('button,a').getBoundingClientRect().bottom),
    background: getComputedStyle(card.querySelector('button,a')).backgroundColor,
    foreground: getComputedStyle(card.querySelector('button,a')).color,
    radius: getComputedStyle(card.querySelector('button,a')).borderTopLeftRadius
  }))`);
  for (const card of cardGeometry) {
    const [r,g,b] = card.background.match(/\d+/g).map(Number);
    assert.ok(b > r && b > g, 'Workspace action must use the primary blue');
    assert.equal(card.foreground, 'rgb(255, 255, 255)');
    assert.equal(card.radius, cardGeometry[0].radius);
    assert.ok(cardGeometry.filter(c => c.top === card.top).every(c => Math.abs(c.bottom-card.bottom)<=1), 'Onboarding actions misaligned');
  }
  await capture('onboarding');
  console.log('Onboarding card/action positions:', JSON.stringify(cardGeometry));
  await evaluate(`[...document.querySelectorAll('button')].find(el => el.textContent.includes('Acessar demonstração')).click()`);
  await text('AMBIENTE DE DEMONSTRAÇÃO');
  await text('Ambiente de demonstração');
  await navigate('/simulador');
  await text('Nenhuma simulação encontrada');
  await evaluate(`[...document.querySelectorAll('button')].find(b=>b.textContent.includes('Criar simulação fictícia')).click()`);
  await text('Modelo fictício');
  await navigate('/onboarding');
  await text('Começar cadastro');
  await evaluate(`[...document.querySelectorAll('button')].find(el => el.textContent.includes('Começar cadastro')).click()`);
  await fill({legalName: 'Empresa E2E LicitaHub', cnpj: '12.ABC.345/01DE-35'});
  await text('Empresa E2E LicitaHub');
  await navigate('/empresa');
  await text('Natureza jurídica');
  await send('Input.dispatchKeyEvent',{type:'keyDown',key:'Escape',code:'Escape',windowsVirtualKeyCode:27});
  await waitFor(()=>evaluate('!document.querySelector(".mat-mdc-menu-panel")?.classList.contains("mat-mdc-menu-panel-open")'),
    'Company page menu overlay did not close before screenshot');
  const cnpjGeometry=await evaluate(`(() => {const field=document.querySelector('#company-cnpj-input').closest('mat-form-field');const nature=[...document.querySelectorAll('mat-form-field')].find(el=>el.textContent.includes('Natureza jurídica'));const r=field.getBoundingClientRect(),n=nature.getBoundingClientRect();return{fieldTop:r.top,natureTop:n.top};})()`);
  await evaluate('document.querySelector("#company-cnpj-input").closest("mat-form-field").querySelector("app-field-help button").click()');
  await text('não pode ser alterado para vazio');
  await waitFor(()=>evaluate('!document.querySelector(".cdk-overlay-pane .mat-mdc-menu-panel-open")'),
    'Company capture contains an unrelated open menu');
  await capture('company-cnpj-help');
  const cnpjAfter=await evaluate(`(() => {const field=document.querySelector('#company-cnpj-input').closest('mat-form-field');const nature=[...document.querySelectorAll('mat-form-field')].find(el=>el.textContent.includes('Natureza jurídica'));const r=field.getBoundingClientRect(),n=nature.getBoundingClientRect();return{fieldTop:r.top,natureTop:n.top};})()`);
  assert.ok(Math.abs(cnpjGeometry.fieldTop-cnpjAfter.fieldTop)<1&&Math.abs(cnpjGeometry.natureTop-cnpjAfter.natureTop)<1,
    'Opening CNPJ help must not shift the CNPJ or legal-nature fields');
  await send('Input.dispatchKeyEvent',{type:'keyDown',key:'Escape',code:'Escape'});
  await waitFor(()=>evaluate('document.querySelector("app-field-help button")?.getAttribute("aria-expanded")==="false"'),'Escape did not close the CNPJ help overlay');
  const helpTrigger='document.querySelector("app-field-help button")';
  await evaluate(`${helpTrigger}.click()`);
  await text('não pode ser alterado para vazio');
  await evaluate(`${helpTrigger}.click()`);
  await waitFor(()=>evaluate(`${helpTrigger}.getAttribute("aria-expanded")==="false"`),'Second click did not close the CNPJ help overlay');
  await evaluate(`${helpTrigger}.focus()`);
  assert.equal(await evaluate(`document.activeElement===${helpTrigger}`),true,'CNPJ help button must receive keyboard focus');
  await evaluate(`${helpTrigger}.addEventListener('click',()=>window.__fieldHelpKeyboardClick=true,{once:true})`);
  await send('Input.dispatchKeyEvent',{type:'keyDown',key:'Enter',code:'Enter',windowsVirtualKeyCode:13,text:'\r',unmodifiedText:'\r'});
  await send('Input.dispatchKeyEvent',{type:'keyUp',key:'Enter',code:'Enter',windowsVirtualKeyCode:13});
  await waitFor(()=>evaluate(`${helpTrigger}.getAttribute("aria-expanded")==="true"`),
    'Keyboard activation did not open CNPJ help; active='+(await evaluate(`document.activeElement===${helpTrigger}`))+
    '; click='+(await evaluate('window.__fieldHelpKeyboardClick===true')));
  await send('Input.dispatchKeyEvent',{type:'keyDown',key:'Escape',code:'Escape',windowsVirtualKeyCode:27});
  await waitFor(()=>evaluate(`${helpTrigger}.getAttribute("aria-expanded")==="false"`),'Keyboard Escape did not close CNPJ help');
  await send('Emulation.setDeviceMetricsOverride',{width:360,height:800,deviceScaleFactor:1,mobile:true});
  await send('Emulation.setTouchEmulationEnabled',{enabled:true,maxTouchPoints:1});
  await waitFor(()=>evaluate('innerWidth===360'),'CNPJ help mobile viewport did not apply');
  await waitFor(()=>evaluate('document.querySelector(".menu-toggle")?.getAttribute("aria-label")==="Abrir menu"'),
    'Angular shell did not finish switching to mobile navigation');
  const toolbarGeometry=await evaluate(`(()=>{const names=['.menu-toggle','.topbar-context','.company-button','.notification-button','.profile-button'];
    const controls=names.map(selector=>{const el=document.querySelector(selector),r=el.getBoundingClientRect();return{selector,left:r.left,right:r.right,visible:r.width>0}}).filter(x=>x.visible);
    return{width:innerWidth,scrollWidth:document.documentElement.scrollWidth,controls}})()`);
  assert.ok(toolbarGeometry.scrollWidth<=toolbarGeometry.width,'Company header must not overflow on a 360px viewport');
  for(let i=1;i<toolbarGeometry.controls.length;i++)
    assert.ok(toolbarGeometry.controls[i-1].right<=toolbarGeometry.controls[i].left+1,
      `Mobile header controls overlap: ${JSON.stringify(toolbarGeometry.controls)}`);
  await evaluate('window.scrollTo(0,0)');
  await waitFor(()=>evaluate(`new Promise(resolve=>requestAnimationFrame(()=>{const a=${helpTrigger}.getBoundingClientRect();
    requestAnimationFrame(()=>{const b=${helpTrigger}.getBoundingClientRect();resolve(scrollY===0&&Math.abs(a.left-b.left)<.5&&Math.abs(a.top-b.top)<.5)})}))`),
    'CNPJ help trigger layout did not stabilize at mobile width');
  const helpPoint=await evaluate(`(()=>{const trigger=${helpTrigger};const r=trigger.getBoundingClientRect();const hit=document.elementFromPoint(r.left+r.width/2,r.top+r.height/2);
    return{x:r.left+r.width/2,y:r.top+r.height/2,hit:hit===trigger||trigger.contains(hit)}})()`);
  assert.equal(helpPoint.hit,true,'Touch coordinates must target the CNPJ help button after responsive layout settles');
  await evaluate(`window.__fieldHelpTouches=[];for(const type of ['touchstart','touchend','pointerdown','click'])document.addEventListener(type,e=>window.__fieldHelpTouches.push({type,target:e.target?.outerHTML?.slice(0,100),pointerType:e.pointerType}),true)`);
  await send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:helpPoint.x,y:helpPoint.y,id:1,radiusX:1,radiusY:1,force:1}]});
  await send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});
  try { await waitFor(()=>evaluate(`${helpTrigger}.getAttribute("aria-expanded")==="true"`),'Touch activation did not open CNPJ help'); }
  catch(error) { throw new Error(`${String(error)}; touch state: ${await evaluate(`JSON.stringify({events:window.__fieldHelpTouches,point:${JSON.stringify(helpPoint)},trigger:document.querySelector('app-field-help button')?.getBoundingClientRect().toJSON(),active:document.activeElement?.outerHTML?.slice(0,120)})`)}`); }
  const mobileHelp=await evaluate(`(()=>{const p=document.querySelector('.cdk-overlay-pane .help').getBoundingClientRect();return{left:p.left,right:p.right,top:p.top,bottom:p.bottom,width:p.width,viewport:innerWidth}})()`);
  assert.ok(mobileHelp.left>=0&&mobileHelp.right<=mobileHelp.viewport&&mobileHelp.width<=220,'CNPJ help overlay must fit the narrow viewport');
  await capture('company-cnpj-help');
  await send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:mobileHelp.viewport-8,y:40,id:1,radiusX:1,radiusY:1,force:1}]});
  await send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});
  await waitFor(()=>evaluate(`${helpTrigger}.getAttribute("aria-expanded")==="false"`),'Outside touch did not close CNPJ help');
  await send('Emulation.setTouchEmulationEnabled',{enabled:false});
  await send('Emulation.clearDeviceMetricsOverride');
  await navigate('/configuracoes');
  await evaluate('document.querySelector(\'input[name="theme"][value="dark"]\').click()');
  await waitFor(()=>evaluate('document.documentElement.dataset.themeMode==="dark"'),'Dark theme did not apply for field help validation');
  await navigate('/empresa');
  await text('Natureza jurídica');
  await waitFor(()=>evaluate(`!!${helpTrigger}`),'CNPJ help trigger did not render after returning to company settings');
  const narrowDesktopToolbar=await evaluate(`(()=>{const controls=['.topbar-context','.company-button','.notification-button','.profile-button']
    .map(selector=>{const r=document.querySelector(selector).getBoundingClientRect();return{selector,left:r.left,right:r.right}});
    return{width:innerWidth,controls,workspaceLabel:document.querySelector('.company-name')?.textContent.trim(),workspaceAria:document.querySelector('.company-button')?.getAttribute('aria-label')}})()`);
  assert.ok(narrowDesktopToolbar.workspaceLabel?.startsWith('Empresa')&&narrowDesktopToolbar.workspaceAria.includes('Empresa E2E LicitaHub'),
    'Workspace control must visibly identify its name prefix and expose the full name accessibly');
  for(let i=1;i<narrowDesktopToolbar.controls.length;i++)
    assert.ok(narrowDesktopToolbar.controls[i-1].right<=narrowDesktopToolbar.controls[i].left+1,
      `Header controls overlap at the 780px viewport: ${JSON.stringify(narrowDesktopToolbar)}`);
  await evaluate(`${helpTrigger}.click()`);
  await waitFor(()=>evaluate('!!document.querySelector(".cdk-overlay-pane .help")'),'Dark CNPJ help did not render');
  const darkHelp=await evaluate(`(()=>{const el=document.querySelector('.cdk-overlay-pane .help'),form=document.querySelector('app-company-page form');
    return{background:getComputedStyle(el).backgroundColor,color:getComputedStyle(el).color,formBackground:getComputedStyle(form).backgroundColor,
      heading:getComputedStyle(document.querySelector('app-company-page h1')).color}})()`);
  assert.notEqual(darkHelp.background,darkHelp.color,'CNPJ help text must remain distinguishable in dark mode');
  assert.notEqual(darkHelp.formBackground,'rgb(255, 255, 255)','Company form must follow dark mode');
  await capture('company-cnpj-help-dark');
  await evaluate(`${helpTrigger}.click()`);
  await navigate('/configuracoes');
  await evaluate('document.querySelector(\'input[name="theme"][value="light"]\').click()');
  await waitFor(()=>evaluate('document.documentElement.dataset.themeMode==="light"'),'Light theme did not restore after help validation');
  for (const label of ['Dashboard', 'Relatórios', 'Licitações', 'Monitoramento', 'Oportunidades', 'Documentos', 'Propostas', 'Contratos', 'Agenda', 'Minha empresa', 'Equipe', 'Convites', 'Papéis e permissões', 'Configurações']) {
    await text(label);
  }
  await simulation.company();
  await navigate('/monitoramento');
  await text('Comece criando um perfil');
  await evaluate('document.querySelector(".company-button").click()');
  await clickButton('Espaço pessoal');
  await navigate('/monitoramento');
  await text('QA Monitoramento Atualizado');
  await evaluate('window.confirm=()=>true');
  await clickButton('Excluir');
  await waitFor(async()=>evaluate('!document.body.textContent.includes("QA Monitoramento Atualizado")'), 'Personal monitoring profile was not deleted');
  await navigate('/dashboard');
  await text('Visão comercial');
  await text('QA Agenda browser task edited');
  await navigate('/relatorios');
  await text('Relatórios');
  await evaluate(`(() => {const field=document.querySelectorAll('.filters input[type="date"]')[1];const date=new Date();date.setDate(date.getDate()+7);const value=date.getFullYear()+'-'+String(date.getMonth()+1).padStart(2,'0')+'-'+String(date.getDate()).padStart(2,'0');const setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;setter.call(field,value);field.dispatchEvent(new Event('input',{bubbles:true}));})()`);
  await selectMaterialOption('Relatório','Tarefas');
  await clickButton('Consultar');
  await text('QA Agenda browser task edited');
  await waitFor(()=>evaluate('!!document.querySelector(".exports button") && !document.querySelector(".exports button").disabled'),
    'Filtered report query did not finish before export');
  await capture('reports');
  await send('Browser.setDownloadBehavior',{behavior:'allow',downloadPath:directory,eventsEnabled:true});
  await clickButtonWithUserGesture('Exportar CSV');
  const reportCsv=await waitFor(async()=>{const file=(await readdir(directory)).find(name=>/^licitahub-tasks-.*\.csv$/.test(name));return file?directory+'/'+file:null;},'Filtered CSV report was not downloaded');
  const csvBody=(await readFile(reportCsv)).toString('utf8');
  assert.ok(csvBody.startsWith('\uFEFF')&&csvBody.includes('Espaço pessoal')&&csvBody.includes('Tarefas')&&csvBody.includes('QA Agenda browser task edited'),
    'CSV must include the workspace, report type and filtered persisted task');
  await clickButtonWithUserGesture('Exportar PDF');
  const reportPdf=await waitFor(async()=>{const file=(await readdir(directory)).find(name=>/^licitahub-tasks-.*\.pdf$/.test(name));if(!file)return null;const path=directory+'/'+file;const bytes=await readFile(path);return bytes.subarray(0,5).toString()==='%PDF-'&&bytes.length>500?path:null;},'Filtered PDF report was not downloaded or was empty');
  assert.ok(reportPdf.endsWith('.pdf'));
  await evaluate('document.querySelector(".company-button").click()');
  await clickButton('Empresa E2E LicitaHub');
  await navigate('/dashboard');
  await text('Empresa E2E LicitaHub');
  await navigate('/indisponivel/monitoramento');
  await text('Este módulo ainda não está disponível');
  await navigate('/convites');
  await text('Convites');
  await fill({email: secondEmail});
  await text('Convite registrado para processamento');
  const invitationLink = await link('/aceitar-convite', secondEmail);
  await navigate('/dashboard');
  await text('Empresa E2E LicitaHub');
  const authenticatedRoutes = [
    {path:'/onboarding',name:'onboarding',marker:'Como deseja continuar?'},
    {path:'/dashboard',name:'dashboard',marker:'Visão comercial'},
    {path:'/empresa',name:'company',marker:'Minha empresa'},
    {path:'/licitacoes',name:'procurement',marker:'Licitações'},
    {path:'/monitoramento',name:'monitoring',marker:'Monitoramento'},
    {path:'/simulador',name:'simulator',marker:'Simular licitação'},
    {path:'/oportunidades',name:'opportunities-kanban',marker:'Oportunidades'},
    {path:'/documentos',name:'documents',marker:'Documentos'},
    {path:'/propostas',name:'proposals',marker:'Propostas'},
    {path:'/contratos',name:'contracts',marker:'Contratos'},
    {path:'/agenda',name:'agenda',marker:'Agenda'},
    {path:'/relatorios',name:'reports',marker:'Relatórios'},
    {path:'/configuracoes',name:'settings',marker:'Configurações'},
  ];
  for (const mode of ['light','dark','system']) {
    await navigate('/configuracoes');
    await text('Configurações');
    await evaluate(`document.querySelector('input[name="theme"][value="${mode}"]').click()`);
    await waitFor(() => evaluate(`document.documentElement.dataset.themeMode === '${mode}'`), `Theme ${mode} did not apply before route matrix`);
    if (mode === 'system') {
      await send('Emulation.setEmulatedMedia',{features:[{name:'prefers-color-scheme',value:'dark'}]});
      await waitFor(()=>evaluate('document.documentElement.dataset.systemDark === "true"'),'Automatic theme did not switch to dark for route matrix');
    }
    await navigate('/dashboard');
    await responsiveMatrix(authenticatedRoutes);
  }
  await send('Emulation.setEmulatedMedia',{features:[]});
  await navigate('/configuracoes');
  await evaluate('document.querySelector(\'input[name="theme"][value="light"]\').click()');
  await navigate('/dashboard');
  await text('Empresa E2E LicitaHub');
  await send('Emulation.setDeviceMetricsOverride', {width:390,height:844,deviceScaleFactor:1,mobile:true});
  await waitFor(() => evaluate('matchMedia("(max-width: 760px)").matches'), 'Mobile layout breakpoint did not activate');
  await waitFor(() => evaluate('document.querySelector(".menu-toggle").getAttribute("aria-expanded") === "false"'), 'Mobile navigation did not start closed');
  await evaluate('document.querySelector(".menu-toggle").click()');
  await waitFor(() => evaluate('document.querySelector(".menu-toggle").getAttribute("aria-expanded") === "true"'), 'Mobile navigation did not open');
  await evaluate(`document.querySelector('a[href="/propostas"]').click()`);
  await text('Propostas');
  assert.ok(await evaluate('document.documentElement.scrollWidth<=innerWidth'), 'Proposal page overflows its mobile viewport');
  await waitFor(() => evaluate('document.querySelector(".menu-toggle").getAttribute("aria-expanded") === "false"'), 'Mobile navigation did not close after selection');
  await send('Emulation.clearDeviceMetricsOverride');
  await navigate('/dashboard');
  await text('Empresa E2E LicitaHub');
  assert.deepEqual((await evaluate('Object.keys(sessionStorage)')).sort(), ['licitahub.active-workspace']);
  assert.match(await evaluate('sessionStorage.getItem("licitahub.active-workspace")'), /^[0-9a-f-]{36}$/);
  assert.deepEqual((await evaluate('Object.keys(localStorage)')).sort(),
    ['licitahub.auth.epoch', `licitahub.preference.${accountId}.sidebar-width`,
      `licitahub.preference.${accountId}.theme`, 'licitahub.verification-resend-until'].sort());
  assert.match(await evaluate('localStorage.getItem("licitahub.auth.epoch")'), /^active:[0-9a-f-]{36}$/);
  assert.match(await evaluate('localStorage.getItem("licitahub.verification-resend-until")'), /^[0-9]{13}$/);
  const cookies = (await send('Network.getCookies', {urls:[origin + '/api/v1/auth/refresh']})).cookies;
  const refresh = cookies.find(cookie => cookie.name === 'licitahub_refresh');
  assert.ok(refresh?.httpOnly && refresh.sameSite === 'Lax');
  const beforeReload = await evaluate('performance.timeOrigin');
  await reloadPage();
  await waitFor(async () => (await evaluate('performance.timeOrigin')) !== beforeReload, 'Page did not reload');
  await text('Empresa E2E LicitaHub');
  await navigate('/onboarding');
  await text('Como deseja continuar?');
  await text('Empresa E2E LicitaHub');
  await evaluate(`[...document.querySelectorAll('button')].find(el => el.textContent.includes('Empresa E2E LicitaHub')).click()`);
  await waitFor(() => evaluate('location.pathname === "/dashboard"'), 'Business workspace selection did not return to the dashboard');
  await text('Empresa E2E LicitaHub');
  const afterReload = await send('Network.getCookies', { urls: [origin + '/api/v1/auth/refresh'] });
  const rotated = afterReload.cookies.find(cookie => cookie.name === 'licitahub_refresh');
  assert.ok(rotated && rotated.value !== refresh.value, 'Reload did not rotate the token');
  const { targetId } = await send('Target.createTarget', { url: 'about:blank' });
  const secondTab = await connect(targetId);
  ws = secondTab;
  await navigate('/sessoes');
  await text('Sessão atual');
  const secondTime = await evaluate('performance.timeOrigin');
  ws = firstTab;
  const firstTime = await evaluate('performance.timeOrigin');
  const firstUrl = await evaluate('location.href');
  const reloadFirst = send('Page.navigate', { url: firstUrl });
  ws = secondTab;
  const secondUrl = await evaluate('location.href');
  const reloadSecond = send('Page.navigate', { url: secondUrl });
  await Promise.all([reloadFirst, reloadSecond]);
  await waitFor(async () => (await evaluate('performance.timeOrigin')) !== secondTime, 'Second tab did not reload');
  await text('Sessão atual');
  ws = firstTab;
  await waitFor(async () => (await evaluate('performance.timeOrigin')) !== firstTime, 'First tab did not reload');
  await text('Empresa E2E LicitaHub');
  ws = secondTab;
  await navigate('/cadastro');
  await text('Crie sua conta');
  await fill({ email: secondEmail, password: prior, passwordConfirmation: prior });
  await text('Solicitação registrada');
  const registrationCookies = (await send('Network.getCookies', { urls: [origin + '/api/v1/auth/email-verifications'] })).cookies;
  assert.ok(registrationCookies.some(cookie => cookie.name === 'licitahub_registration' && cookie.httpOnly), 'Registration proof cookie was not present in the second tab');
  await navigate(await link('/verificar-email', secondEmail));
  await text('Confirme seu e-mail');
  await evaluate('document.querySelector("form").requestSubmit()');
  await text('E-mail confirmado');
  await navigate('/entrar');
  await text('Acesse sua conta');
  await fill({ email: secondEmail, password: prior });
  await text('Resumo calculado a partir dos registros deste espaço.');
  await waitFor(() => evaluate('document.documentElement.dataset.themeMode === "light"'), 'Second account inherited the previous account theme');
  await navigate(invitationLink);
  await text('Revise o convite recebido');
  await evaluate(`document.querySelector('button').click()`);
  try { await text('Empresa E2E LicitaHub'); }
  catch (error) { throw new Error(error.message + '; invite response statuses: ' + JSON.stringify(relevantResponses)); }

  ws = firstTab;
  await waitFor(() => evaluate('location.pathname === "/entrar"'), 'The previous tab did not react to the account switch');
  await text('Acesse sua conta');
  await fill({ email, password: prior });
  await text('Resumo calculado a partir dos registros deste espaço.');
  await navigate('/onboarding');
  await text('Como deseja continuar?');
  await text('Empresa E2E LicitaHub');
  await evaluate(`[...document.querySelectorAll('button')].find(el => el.textContent.includes('Empresa E2E LicitaHub')).click()`);
  await waitFor(() => evaluate('location.pathname === "/dashboard"'), 'Business workspace selection did not return to the dashboard');
  await text('Empresa E2E LicitaHub');
  await waitFor(() => evaluate('!!document.querySelector(".profile-button")'), 'Authenticated application shell did not render');
  await evaluate('document.querySelector(".profile-button").click()');
  await evaluate(`document.querySelector('a[href="/alterar-senha"]').click()`);
  await text('Altere sua senha');
  await evaluate('document.querySelector(".profile-button").click()');
  await evaluate('[...document.querySelectorAll("button")].find(el => el.textContent.trim() === "Sair").click()');
  await text('Acesse sua conta');
  await navigate('/recuperar-senha');
  await text('Recupere sua conta');
  await fill({email});
  await text('Digite o código');
  await fill({code: await recoveryCode(email)});
  await text('Defina uma nova senha');
  await fill({newPassword: replacement, passwordConfirmation: replacement});
  await text('Senha redefinida. Entre com a nova senha.');
  await navigate('/entrar');
  await text('Acesse sua conta');
  await fill({email, password: replacement});
  await text('Resumo calculado a partir dos registros deste espaço.');
  await navigate('/onboarding');
  await text('Como deseja continuar?');
  await text('Empresa E2E LicitaHub');
  await evaluate(`[...document.querySelectorAll('button')].find(el => el.textContent.includes('Empresa E2E LicitaHub')).click()`);
  await waitFor(() => evaluate('location.pathname === "/dashboard"'), 'Business workspace selection did not return to the dashboard');
  await text('Empresa E2E LicitaHub');
  await navigate('/sessoes');
  await text('Sessão atual');
  await navigate('/alterar-senha');
  await text('Altere sua senha');
  await fill({currentPassword: replacement, newPassword: 'browser-fixture-changed'});
  await text('Senha alterada');
  await navigate('/entrar');
  await text('Acesse sua conta');
  await fill({email, password: 'browser-fixture-changed'});
  await text('Resumo calculado a partir dos registros deste espaço.');
  await navigate('/sessoes');
  await text('Sessão atual');
  await evaluate(`[...document.querySelectorAll('button')].find(el => el.textContent.trim() === 'Revogar').click()`);
  await text('Acesse sua conta');
  await send('Page.navigate', {url: origin + '/sessoes'});
  await waitFor(() => evaluate('location.pathname === "/entrar"'), 'Revoked session did not redirect a protected deep link to login');
  await text('Acesse sua conta');
  const pncpBrowserCheck = process.env.BROWSER_SMOKE_SKIP_EXTERNAL_PNCP === '1'
    ? 'live PNCP query skipped (external dependency unavailable in this run)'
    : 'PNCP search/details/personal simulation';
  const browserErrors=browserDiagnostics.filter(entry=>entry.exception||entry.console==='error');
  assert.deepEqual(browserErrors,[],'Chrome reported runtime or console errors: '+JSON.stringify(browserErrors));
  console.log(`Browser verified: agenda task/subtask create, edit, monthly recurrence, complete/reopen, duplicate, archive/restore, period navigation and module filtering in personal workspace; simulated contract creation/detail; document upload/list/download/version, expiry state, checklist link/status, and NOT_SCANNED warning; opportunity create/edit, accessible stage changes and persistence, invalid-transition position restore, filtering, archive/restore and responsive layout; monitoring profile lifecycle, matching/reasons, favorites/discard, in-app notification, Mailpit preference, workspace isolation, ${pncpBrowserCheck}, simulator, registration, email verification, onboarding, business creation, invitations, session restore/rotation/revocation, recovery, logout, and mobile navigation.`);
} finally {
  for (const socket of pages) socket.close();
}
