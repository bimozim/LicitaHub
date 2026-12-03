# ADR 0005 — Gerenciamento e segurança de dependências npm

**Estado:** aceito na consolidação da Fase 01.

## Contexto e problema

O front-end usa Angular 21, Angular CLI 21.2.31, Material 21, Node 22 e npm 10.9.9. O lockfile fixa a resolução. A auditoria inicial encontrou 10 entradas moderadas e uma alta. Os avisos próprios pertenciam a `glob`, `minimatch` e `tar`. As outras entradas apontavam à cadeia de desenvolvimento do CLI. A árvore consultada com `--omit=dev` teve zero entradas. A geração original do lockfile também evidenciou uma falha do Arborist em `loadPeerSet`.

## Alternativas

- Atualizar dentro das faixas declaradas pelos consumidores seria a primeira opção. As faixas atuais selecionam as linhas vulneráveis de `glob`, `minimatch` e `tar`. O CLI 21.2.31 é o último patch da linha 21 encontrado no registry e fixa `pacote@21.5.1`.
- Aplicar overrides transitivos permite manter as versões do framework e do CLI. As versões principais candidatas exigem testes das APIs usadas pelos consumidores.
- Trocar a linha do Angular CLI exigiria nova verificação da stack e aprovação da mudança. O relatório do npm sugere uma versão principal para parte da árvore, sem comprovar compatibilidade com o Angular escolhido.

## Decisão e justificativa

Fixar `glob@14.0.6` e `minimatch@11.0.8` para os caminhos atualmente presentes na árvore. A primeira versão da proposta restringiu os overrides à ramificação do CLI. O npm 10.9.9 gerou um lockfile que o próprio `npm ci` rejeitou, exigindo cópias adicionais das versões antigas. Os overrides na raiz resolveram uma versão por pacote no grafo atual, em que todos os consumidores pertencem ao CLI. Como novos consumidores também poderão receber esses overrides, revisar o alcance antes de adicionar dependências.

Preservar `tar@7.5.24` na árvore e registrar o aviso alto. Em cópias descartáveis, `tar@8.0.2` e `8.1.0` fizeram `pacote.extract` falhar com `this.dest.on is not a function`. O `Minipass.pipe` nessa cadeia espera um destino com interface de eventos Node e o objeto retornado pela extração por stream no `tar` 8 é incompatível com esse uso. Tanto `pacote` quanto `node-gyp` declaram `tar` 7. Corrigir somente a cópia de `node-gyp` manteria o aviso por `pacote`. [Avisos de segurança do tar](https://github.com/isaacs/node-tar/security/advisories) · [Release tar 8](https://github.com/isaacs/node-tar/releases/tag/v8.0.0)

Preservar o override de Vite 7.3.8 junto ao Vitest. Ele mantém a versão usada pelo builder dentro da faixa declarada pelo Vitest. A falha do Arborist foi observada ao resolver peers. A hipótese de que a seleção de Vite 8 iniciou a cadeia problemática é sustentada pelo log, com o gatilho interno exato ainda em aberto.

## Consequências e verificação

- Gerar e revisar o `package-lock.json` com npm 10.9.9. Validar com `npm ci` em cópia limpa, `npm ls`, auditoria completa e auditoria de produção.
- Exercitar extração por `pacote`, normalização com `glob`, seleção por arquivos de ignore, cache, delegação TUF e instalação de cabeçalhos locais pelo `node-gyp`. As regressões são executadas por `npm run test:toolchain` sem registro remoto em tempo de teste.
- Em futuras mudanças, testar em isolamento candidatos de `tar`, incluindo extração por `pacote`. A remoção do aviso alto depende de uma cadeia que aceite a linha corrigida ou de uma correção compatível do fornecedor.
- O risco residual é de cadeia de fornecimento para desenvolvimento e futuros ambientes de build. O aplicativo atual não extrai pacotes enviados pelo usuário. O resultado e a contagem da auditoria estão no diário técnico.
