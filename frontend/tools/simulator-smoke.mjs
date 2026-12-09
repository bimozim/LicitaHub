import assert from 'node:assert/strict';

export function simulatorChecks({evaluate, navigate, waitFor, text, send, capture}) {
  async function click(label) {
    const expression = `[...document.querySelectorAll('button')].find(b => !b.disabled && b.textContent.trim() === ${JSON.stringify(label)})`;
    try { await waitFor(() => evaluate('!!'+expression), 'Missing enabled action '+label); }
    catch {
      const diagnostic = await evaluate('JSON.stringify({path:location.pathname,buttons:[...document.querySelectorAll(".procurement-card button")].slice(0,2).map(b=>({text:b.textContent.trim(),innerText:b.innerText,html:b.outerHTML})),cards:[...document.querySelectorAll(".procurement-card")].map(c=>c.textContent.trim().slice(0,300))})');
      throw new Error('Missing enabled action ' + label + ': ' + diagnostic);
    }
    await evaluate(expression+'.click()');
  }
  async function input(label, value) {
    await evaluate(`(() => {
      const label = [...document.querySelectorAll('label')].find(l => l.textContent.trim().startsWith(${JSON.stringify(label)}));
      const field = label.querySelector('input,textarea,select');
      field.value = ${JSON.stringify(value)};
      field.dispatchEvent(new Event(field.tagName === 'SELECT' ? 'change':'input',{bubbles:true}));
    })()`);
  }
  async function start() {
    await navigate('/simulador');
    await text('Nenhuma simulação encontrada');
  }
  async function personal() {
    await start();
    await evaluate(`document.querySelector('[aria-label="Como funciona o simulador"]').click()`);
    await text('Os resultados são estimativas');
    assert.ok(await evaluate('document.querySelector("app-field-help button").getAttribute("aria-expanded")==="true"'));
    await evaluate(`document.querySelector('[aria-label="Como funciona o simulador"]').click()`);
    await waitFor(() => evaluate('document.querySelector("app-field-help button").getAttribute("aria-expanded")==="false"'),
      'Simulator help did not close when its trigger was clicked again');
    await click('Criar simulação fictícia');
    await input('Modelo fictício','0');
    await click('Aplicar modelo');
    await input('Modalidade simulada','Disputa de teste');
    await click('Salvar rascunho');
    await text('Rascunho salvo.');
    await click('5. Propostas');
    await input('Redução no preço','15');
    await click('Adicionar concorrente');
    await input('Concorrente fictício','Concorrente ilustrativo');
    await input('Proposta total','28000');
    await click('6. Resultado');
    await click('Calcular e salvar');
    await text('Resultado calculado e salvo.');
    await text('Classificação educacional');
    await text('Concorrente ilustrativo (fictício)');
    await evaluate(`document.querySelector('app-simulation-results').scrollIntoView({block:'start'})`);
    await capture('simulation-result');
    await click('← Voltar ao histórico');
    await text('Equipamentos de informática');
    await navigate('/simulador');
    await text('Equipamentos de informática');
    await click('Abrir');
    await text('Equipamentos de informática · Calculada');
    await send('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});
    await waitFor(() => evaluate('innerWidth === 390'), 'Mobile simulator viewport not active');
    await waitFor(() => evaluate(`document.querySelector('mat-sidenav').getBoundingClientRect().right <= 1 && document.querySelector('mat-sidenav-content').getBoundingClientRect().left <= 1`),'Mobile drawer transition did not finish');
    assert.ok(await evaluate('document.documentElement.scrollWidth<=innerWidth'), 'Simulator overflows mobile viewport');
    await evaluate(`document.querySelector('app-simulation-results').scrollIntoView({block:'start'})`);
    await capture('simulation-mobile');
    await send('Emulation.clearDeviceMetricsOverride');
    await navigate('/configuracoes'); await text('Consultar e encerrar sessões');
    await navigate('/indisponivel/contratos'); await text('Este módulo ainda não está disponível');
  }
  async function company() {
    await navigate('/empresa');
    await text('Natureza jurídica');
    await waitFor(() => evaluate(`document.querySelector('#company-cnpj-input')?.value === '12ABC34501DE35'`),'Registered CNPJ did not load');
    const helpButton = `document.querySelector('[aria-label="Ajuda sobre o CNPJ"]')`;
    const getRect = () => evaluate(`document.querySelector('input[formcontrolname="legalNature"]').getBoundingClientRect().toJSON()`);
    const before = await getRect();
    await evaluate(helpButton+'.click()');
    await text('O CNPJ da empresa não pode ser alterado para vazio.');
    assert.deepEqual(await getRect(), before);
    await capture('company-help');
    await send('Input.dispatchKeyEvent',{type:'keyDown',key:'Escape',code:'Escape',windowsVirtualKeyCode:27});
    await waitFor(() => evaluate(helpButton+'.getAttribute("aria-expanded")==="false"'), 'Escape did not dismiss CNPJ help');
    await evaluate(helpButton+'.click()'); await text('O CNPJ da empresa não pode ser alterado para vazio.');
    await evaluate('document.querySelector("h1").click()');
    await waitFor(() => evaluate(helpButton+'.getAttribute("aria-expanded")==="false"'), 'Outside click did not dismiss CNPJ help');
    await start();
    await click('Simular com Empresa E2E LicitaHub');
    await input('Título','Planejamento da empresa de teste');
    await click('Salvar rascunho');
    await text('Rascunho salvo.');
    await click('← Voltar ao histórico');
    await text('Planejamento da empresa de teste');
    assert.ok(!(await evaluate('document.body.textContent.includes("Equipamentos de informática")')));
  }
  async function procurement() {
    if (process.env.BROWSER_SMOKE_SKIP_EXTERNAL_PNCP === '1') {
      console.log('External PNCP browser journey skipped by explicit environment flag.');
      return;
    }
    await navigate('/licitacoes');
    await text('Consulte contratações públicas reais publicadas no PNCP.');
    await click('Pesquisar no PNCP');
    let completed = false;
    for (let attempt = 0; attempt < 600; attempt++) {
      completed = await evaluate('!!document.querySelector(".procurement-card") || !!document.querySelector(".error-message")');
      if (completed) break;
      await new Promise(resolve => setTimeout(resolve, 150));
    }
    if (!completed) {
      const diagnostic = await evaluate('JSON.stringify({path:location.pathname,button:[...document.querySelectorAll("button")].find(b=>b.textContent.includes("Pesquisar no PNCP"))?.disabled,content:document.body.textContent.slice(-600),requests:performance.getEntriesByType("resource").filter(e=>e.name.includes("/api/v1/procurements")).map(e=>({name:e.name,status:e.responseStatus,duration:Math.round(e.duration)}))})');
      throw new Error('PNCP query did not finish within 90 seconds: ' + diagnostic);
    }
    const queryError = await evaluate('document.querySelector(".error-message")?.textContent.trim() || ""');
    const pncpResponses = await evaluate('performance.getEntriesByType("resource").filter(entry => entry.name.includes("/api/v1/procurements")).map(entry => ({name:entry.name.split("?")[0],status:entry.responseStatus}))');
    if (queryError) throw new Error('PNCP query failed in the browser: ' + queryError + ' ' + JSON.stringify(pncpResponses));
    if (!(await evaluate('!!document.querySelector(".procurement-card")'))) throw new Error('PNCP query returned no contracts for modality 6.');
    await capture('pncp-list');
    await click('Ver detalhes');
    await text('Itens publicados pelo PNCP', 800);
    await click('Iniciar simulação neste espaço');
    await text('Simulação iniciada com dados públicos do PNCP.');
    await text('custos próprios e valores ofertados precisam ser informados');
  }
  return {personal, company, procurement};
}
