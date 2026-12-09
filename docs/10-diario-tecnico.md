# Diário técnico — Fase 01

## 1. Preparação e dependências

O repositório começou na branch `main`, sem commits e com `docs/adr/` vazio. A estrutura separa builds Maven e npm para que as ferramentas de cada ecossistema continuem independentes. O `pom.xml` usa o parent fixado do Spring para resolver um conjunto coerente de dependências. Os scripts `backend/mvnw` e `backend/mvnw.cmd`, com `.mvn/wrapper/maven-wrapper.properties`, selecionam Maven 3.9.12 independentemente do Maven global. As versões npm diretas são explícitas e o lockfile fixa as transitivas.

O Maven Central retornou HTTP 200 para o parent Spring Boot 3.5.16. Esse release satisfaz Java 21 e é o último lançamento com suporte open source da série. A escolha mantém a stack aprovada para a fundação e deixa a adoção de uma linha suportada ou de suporte comercial como decisão anterior a uma implantação empresarial. Usar faixas flutuantes no manifest ou depender dos executáveis globais para construir reduziria a reprodutibilidade. [Fim do suporte open source](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/) · [Compatibilidade Angular](https://angular.dev/reference/versions)

## 2. Banco, ambiente e tempo

`docker-compose.yml` disponibiliza PostgreSQL 17.12, com volume nomeado e verificação `pg_isready`. A publicação no loopback restringe o acesso à máquina local. `.env.example` descreve a configuração e `.gitignore` exclui o arquivo local. No Spring, `application.yml` concentra o comportamento comum e os arquivos por perfil fornecem ou isolam a configuração de cada ambiente.

O Flyway prepara o esquema `licitahub`, aplica `V1__document_application_schema.sql` e grava o histórico. O comentário PostgreSQL identifica o esquema como gerenciado pelo Flyway e fornece um efeito persistente verificável sem tabelas de teste ou regras de negócio. O JPA inicializa depois da migração e o Hibernate usa `validate`. Alterar a V1 depois da aplicação pode causar divergência de checksum. Uma evolução legítima deverá ser uma nova migração. Gerar DDL pelo Hibernate foi descartado porque não manteria o histórico deliberado de alterações. [ADR do banco](adr/0003-postgresql-flyway.md)

O pool executa `SET TIME ZONE 'UTC'` por conexão. Hibernate também usa UTC no JDBC, o que reduz a dependência do fuso padrão da JVM. Jackson tem padrão UTC para tipos afetados pela sua configuração. Novos instantes deverão usar `Instant` e uma coluna PostgreSQL apropriada para um instante. Quando houver significado de horário civil, a regra deverá preservar a zona IANA em campo próprio e seguir o contrato oficial. HTTP, compilação, SQL e HTML usam UTF-8. Os testes consultam a zona da sessão, o encoding e o comentário com acentos.

## 3. Fronteira HTTP e front-end

`LicitaHubApplication` inicia o Spring. `StatusController` usa um DTO imutável, `StatusResponse`, como contrato de transporte. `ApiExceptionHandler` usa o mecanismo de Advice do Spring MVC para padronizar erros. Preserva status e cabeçalhos de protocolo e entrega texto genérico. Exceções imprevistas são registradas no servidor. Testes cobrem 404, 405 e 500 com um controlador simulado via Mockito para injetar a falha. Tratamento por controlador repetiria verificações e facilitaria divergências. Falhas de infraestrutura anteriores ao MVC ficam a cargo do servidor, com os campos sensíveis desabilitados na configuração padrão de erro.

O Actuator expõe apenas saúde, sem detalhes e em interface local separada. `app.routes.development.ts` habilita o diagnóstico por substituição de arquivo em desenvolvimento. `app.config.ts` registra injeção de dependências para router e HTTP. O proxy encaminha requisições relativas de `/api` ao servidor 8080. Um CORS amplo ou endereços absolutos no código do cliente criariam configuração local desnecessária. Em produção, a rota e o proxy local ficam ausentes.

O componente `status.ts` solicita o DTO via `HttpClient`, usa RxJS para timeout e cancelamento ao destruir o componente, e representa o estado renderizado com Signal. `status.html` mostra sucesso ou uma mensagem genérica após falha HTTP, timeout ou payload inesperado. O botão permite repetir a consulta após a resposta. A tela usa Angular Material com tema SCSS. O estado é local ao componente. Uma store global acrescentaria custo para uma única consulta isolada.

## 4. Falhas e decisões de execução

- O sandbox inicialmente recusou o socket Docker e o DNS para npm e Maven Central. As operações necessárias foram executadas com autorização específica. O Engine confirmou 29.6.2. O Testcontainers usou o socket do Docker Desktop por configuração de processo e executou Ryuk com a limpeza de contêineres disponível.
- O Compose encontrou a porta 5432 em uso. A validação passou a usar 55432 no arquivo temporário protegido. O serviço existente foi preservado.
- O comando global `ng version` reportou uma versão npm vazia. O manifesto instalado confirmou CLI 21.2.31. A geração isolada com `npm exec` usou o CLI fixado e funcionou. A causa da saída vazia na primeira inspeção permanece sem confirmação.
- A geração do lockfile reproduziu `Cannot read properties of null (reading 'edgesOut')`, mesmo com cache dedicado e sem `node_modules`. O log localizou a falha no Arborist do npm 10.9.9, em `loadPeerSet`, ao construir a árvore de peers associada ao Vitest. O código do resolvedor acessava `node.parent.edgesOut` com pai nulo. Os metadados indicaram que Vitest 4.1.12 aceitaria Vite 8, cujo ramo de ferramentas opcionais apareceu imediatamente antes da falha, enquanto o builder Angular 21.2.31 usa Vite 7.3.8. O override em `package.json` limita o Vite do Vitest à mesma versão do builder, dentro da faixa suportada. A interpretação da cadeia de peers é baseada nos logs. O gatilho exato dentro do Arborist continua sem reprodução isolada do gerenciador.

## 5. Perguntas de entrevista

1. **Quem altera o esquema e por que manter o Hibernate em `validate`?** O Flyway executa SQL versionado e mantém checksums. O Hibernate valida os mapeamentos disponíveis. Nesta etapa a prova do esquema vem da migração em PostgreSQL, pois ainda não existem entidades de negócio.
2. **Qual a diferença entre o diagnóstico Angular e o Actuator?** O diagnóstico prova o caminho navegador, proxy e Spring MVC. O Actuator agrega indicadores de saúde e usa interface de gerenciamento separada.
3. **Por que testar com PostgreSQL real?** Dialeto, catálogo, formatos, migrações e comportamento do driver são exercitados na mesma família de banco usada no desenvolvimento.
4. **O que ocorre com uma falha MVC inesperada?** O Advice mantém o contexto da exceção no servidor e publica um Problem Detail genérico com HTTP 500. O teste usa um marcador artificial para verificar ausência do detalhe interno.
5. **Por que manter o fuso de origem se a persistência usa UTC?** UTC preserva o ponto na linha do tempo. A zona IANA preserva o significado do horário civil e permite aplicar regras locais, inclusive mudanças de offset.
6. **Por que separar proxy e rota por ambiente?** O proxy local mantém a origem no navegador e simplifica o desenvolvimento. A configuração produtiva deixa a superfície de diagnóstico fora do cliente e do back-end.
7. **Qual o papel do `package-lock.json` e do Maven Wrapper?** O lockfile registra dependências diretas e transitivas resolvidas. O wrapper fixa a distribuição Maven, enquanto o parent e seu BOM fixam versões base do grafo Java.

## 6. Evidências da execução

| Verificação executada | Resultado |
|---|---|
| `mvn wrapper:wrapper -Dmaven=3.9.12 -Dtype=only-script` | Wrapper 3.3.4 com distribuição Maven 3.9.12 |
| `./mvnw -B -ntp clean verify` com Docker Desktop | `BUILD SUCCESS`. Seis testes, zero falhas, erros ou ignorados. JAR em `backend/target/licitahub-0.1.0-SNAPSHOT.jar` |
| `npm install --package-lock-only` e `npm ci` após o ajuste do Vite | Lockfile gerado. Instalação limpa de 475 pacotes concluída com npm 10.9.9 e a árvore de peers ativa |
| `npm test -- --watch=false` | Quatro testes passaram, em dois arquivos |
| `npm run build` | Build de produção em `frontend/dist/frontend/`. Bundle inicial de 213,69 kB, estimativa de 56,72 kB transferidos. Rota local ausente da configuração produtiva |
| `npm run ng -- version` | CLI e builder 21.2.31, Angular 21.2.27, Material e CDK 21.2.14, RxJS 7.8.2, TypeScript 5.9.3 e Vitest 4.1.12 |
| `docker compose config --quiet`, `up -d --wait` e `ps` | Configuração validada e PostgreSQL 17.12 saudável em 127.0.0.1:55432 |
| `psql` no Compose e `docker compose restart postgres` | O histórico manteve a V1 com sucesso e checksum `-1173010724` antes e depois do reinício |
| `curl` no servidor Angular e no Actuator | `/api/v1/status` via porta 4200 retornou `{"status":"ok"}`. Porta 8081 retornou `{"status":"UP"}` em `health`. `env` na porta de gerenciamento e `health` na porta da API retornaram 404 |
| Chrome headless na rota `/status` | Com Spring ativo, a tela exibiu “A API respondeu com sucesso.”. Com Spring parado, o proxy retornou HTTP 500 e a tela exibiu a mensagem genérica “Não foi possível verificar a conexão com a API.” |
| `npm audit` e `npm audit --omit=dev` | A auditoria completa reportou 10 avisos moderados e um alto. A árvore de produção apresentou zero avisos no momento da consulta |

O JAR confirmou Spring Boot 3.5.16, Hibernate 6.6.53.Final, Flyway 11.7.2 e driver PostgreSQL 42.7.11. A suíte usou JUnit Jupiter 5.12.2, Mockito 5.17.0 e Testcontainers 1.21.4. O ambiente efetivo usou Corretto 21.0.12, Node 22.23.5, Docker CLI 29.10.1, Engine 29.6.2 e Compose 5.3.1.

Os avisos npm estão na cadeia de dependências de desenvolvimento. O de severidade alta envolve `tar`. O relatório propôs, para parte da cadeia do CLI, mudar a versão principal. A fundação mantém o CLI fixado conforme aprovação e não aplica correções forçadas. A revisão de dependências de tooling fica pendente, assim como a decisão sobre a linha Spring após o fim do suporte open source da 3.5.x.

## 7. Consolidação da Fase 01

As seções anteriores preservam os resultados históricos da fundação. A configuração vigente usa Spring Boot 4.2.0 e JUnit 6 em Java 21. O JAR passa a se chamar `licitahub-0.1.0.jar`. O Maven continua na versão 3.9.12. O Wrapper verifica SHA-256 ao baixar a distribuição. O hash foi calculado após validar o ZIP contra o SHA-512 publicado no Maven Central, e um teste com cache vazio confirmou a instalação.

### Back-end, perfis e infraestrutura

O `pom.xml` adotou os starters modulares e o Failsafe, usando as versões gerenciadas pelo parent. O Boot 4.2.0 resolveu Spring Data JPA 4.2.0, Hibernate 7.4.15.Final, Hibernate Validator 9.1.6.Final, Jackson 3.1.8, Flyway 12.11.0, PostgreSQL JDBC 42.7.14, Testcontainers 2.0.5, JUnit Jupiter 6.1.3 e Mockito 5.24.0. O teste de erro continuou usando `@MockitoBean` e o contrato JSON preservou o DTO e Problem Details. No Java 21, o Mockito ainda funciona com carregamento dinâmico de agente e emite aviso sobre futura restrição em outros JDKs. O projeto mantém Java 21 nesta etapa.

`StatusController` só registra a rota quando `dev` ou `test` está ativo e `prod` está ausente. Os arquivos `application-dev.yml` e `application-test.yml` também desconsideram sua configuração quando `prod` está ativo, evitando que a ordem dos profiles restabeleça o datasource local ou a política de gerenciamento de testes. `application.yml` usa a nova propriedade de encoding `spring.servlet.encoding` e desativa as sondas automáticas de liveness e readiness. A configuração base mantém o Actuator no loopback e habilita somente health sem detalhes. O JAR é testado em processo separado com isolamento de variáveis Spring herdadas e banco descartável. O teste verifica também a resposta UTF-8 em português.

O Compose passou a usar `pg_isready -h 127.0.0.1` para depender do listener TCP final do contêiner. O `.env` privado da raiz contém a configuração vigente do banco local, com porta 55432 e modo 0600. O volume e a credencial já existente foram preservados. Em máquinas novas, o ponto de partida é `.env.example`. O README e o guia de ambiente explicam como o shell e a IDE fornecem variáveis ao Spring, bem como a rotação em volumes já inicializados.

### Front-end, resolução npm e regressões

A correção preservou Angular 21 e CLI 21.2.31. O lockfile usa `glob@14.0.6` e `minimatch@11.0.8` por overrides na raiz e preserva `tar@7.5.24`. Um override limitado à subárvore do CLI corrigiu o grafo incompletamente sobre o lockfile anterior. Em resolução nova, a variante limitada com apenas glob e minimatch gerou um arquivo que `npm ci` rejeitou com `EUSAGE` e versões faltantes. A resolução final em diretório limpo com overrides na raiz instalou 476 pacotes e manteve o lockfile byte a byte. Nenhum consumidor atual fora da árvore do CLI foi encontrado para os dois overrides.

A auditoria do candidato com `tar@8.0.2` zerou as entradas, mas a extração por `pacote@21.5.1` quebrou. A versão `8.1.0` apresentou a mesma falha. Permanecer na versão compatível mantém o risco alto no ambiente de desenvolvimento. O [ADR de dependências npm](adr/0005-seguranca-dependencias-npm.md) registra as alternativas e o critério de reavaliação.

Os testes Angular novos medem o timeout com relógio virtual e verificam cancelamento pela destruição do componente. O builder de testes adotava a configuração de desenvolvimento por padrão, o que substituía o arquivo que o teste de produção pretendia inspecionar. `angular.json` fixa o alvo produtivo para os testes unitários. O cenário local importa explicitamente suas rotas e continua exercitando o componente lazy e o contrato HTTP. O build de desenvolvimento permanece testado separadamente.

| Auditoria npm | Antes | Depois |
|---|---|---|
| Completa | 10 moderadas e 1 alta | 0 moderadas e 1 alta. O único pacote sinalizado é `tar@7.5.24`, com 19 advisories próprios agrupados em uma entrada |
| Produção, `--omit=dev` | 0 | 0 |

### Perguntas de entrevista

- **Por que testar Actuator depois de empacotar?** Um teste MVC verifica o roteamento em um contexto de teste. Failsafe inicia o artefato entregue e testa os conectores reais, as propriedades efetivas e a superfície HTTP.
- **Por que isolar tanto o controlador quanto os arquivos de profiles?** O registro do bean e o carregamento de configuração são mecanismos diferentes. Corrigir só a rota ainda permitiria que a ordem dos profiles afetasse o datasource ou a porta de gerenciamento.
- **Por que rejeitar um override que zera a auditoria?** O relatório responde sobre o grafo e suas versões. A extração real demonstrou uma quebra de contrato entre streams. Uma correção precisa preservar tanto a segurança quanto os fluxos apoiados pelo ferramental.
- **O que o health check TCP comprova?** Confirma que o listener PostgreSQL está aceitando conexões TCP locais. Migração, autenticação JDBC e funcionamento da API são comprovados pelos testes e pelo diagnóstico correspondentes.

### Resultados verificados na consolidação

| Comando ou evidência | Resultado |
|---|---|
| `./mvnw -v` com cache Wrapper vazio | Download e verificação de integridade concluídos. Maven 3.9.12 em Corretto 21.0.12 |
| `./mvnw -B -ntp clean verify` | `BUILD SUCCESS`. Surefire executou 10 testes e Failsafe executou um teste do JAR. Zero falhas, erros ou ignorados |
| `npm ci` com cache novo, `cmp` e `npm ls` | 476 pacotes instalados, lockfile idêntico byte a byte e versões resolvidas conferidas |
| `npm test -- --watch=false` | Oito testes passaram em três arquivos |
| `npm run test:toolchain` | Três testes passaram no Ubuntu, incluindo extração com `pacote` e instalação local de cabeçalhos pelo `node-gyp` |
| `npm run build` e `npm run build -- --configuration development` | Ambos passaram. O bundle inicial de produção manteve 213,69 kB e o chunk do diagnóstico apareceu apenas no build de desenvolvimento |
| `docker compose config --quiet`, `up -d --wait` e `restart postgres` | PostgreSQL 17.12 saudável com o probe TCP e porta externa 55432. O histórico manteve versão 1, sucesso, checksum `-1173010724` e rank 1. O catálogo permaneceu igual |
| Spring Boot 4.2 sobre o volume existente | Flyway 12 validou o histórico anterior e informou que o esquema estava atualizado. O contêiner foi parado preservando o volume |
| `curl` e Chrome headless com front-end e JAR atualizados | Actuator respondeu `{"status":"UP"}`. A rota via proxy respondeu `{"status":"ok"}`. O navegador exibiu sucesso e, após parar o Spring, apresentou a mensagem genérica de conexão |

O teste de regressão do JAR usa PostgreSQL descartável e conectores de loopback. A verificação com Compose usou o banco local já existente. A instalação npm limpa, os dois builds e o início do Angular foram feitos em uma cópia isolada para preservar o `node_modules` anterior. A execução normal a partir do projeto usa `npm ci` com o lockfile atual.

## 8. Encerramento da Fase 01

O desenvolvedor confirmou a validação manual da aplicação e autorizou o encerramento da fase e o primeiro commit. A versão final verificada no JAR é Spring Boot 4.2.0. Os resultados automatizados da consolidação permanecem registrados acima.

A auditoria npm de encerramento confirmou uma entrada de severidade alta para `tar@7.5.24` na árvore de desenvolvimento e zero entradas na árvore de produção. A atualização segue condicionada à compatibilidade da extração pelo `pacote`. [ADR de segurança npm](adr/0005-seguranca-dependencias-npm.md)

A próxima fase depende de autorização explícita do desenvolvedor.

## 9. Fase 02 — Autenticação e segurança

### Implementação incremental

1. **Spring Security e esquema.** O monólito ganhou os starters Security, OAuth2 Resource Server e Mail, mais `spring-security-test` e Bouncy Castle 1.87 para Argon2id. A versão do provedor foi fixada por estar fora do BOM efetivo. A V2 cria as tabelas de identidade, desafios, famílias, histórico, eventos e limites. A V1 permaneceu byte a byte. JDBC explícito foi escolhido para instruções de trava e consumo condicional com escopo visível.
2. **Cadastro e e-mail.** `AccountService` grava desafios e ativa a conta em transações. `AccountMail` processa solicitações em fila limitada após responder ao cliente e envia somente depois de a transação de emissão confirmar. Em desenvolvimento, Mailpit recebe as mensagens sem entrega externa. Links usam fragmento e as respostas públicas são uniformes.
3. **Login e sessões.** `SessionService` integra Argon2id, versão de credencial, JWT RSA, refresh opaco e revogação. As operações de credencial bloqueiam usuário antes de sessão. Refresh e logout bloqueiam a sessão e não adquirem posteriormente trava de usuário. A operação que detecta replay retorna resultado vazio e deixa a revogação confirmar antes do HTTP 401.
4. **Recuperação e defesa.** Troca e redefinição consomem ou invalidam desafios e revogam sessões. `AuthRateLimiter` usa PostgreSQL e atualização atômica. `IdentityRequestContext` compara origem quando presente e adiciona correlação. O Advice registra a classe da falha, sem logar mensagem ou stack trace que possam carregar dados sensíveis.
5. **Angular e verificação.** Formulários lazy em `features` de identidade sob `frontend/src/app/auth`, Signals para estado, RxJS para HTTP e guard de sessão. O interceptor só envia Bearer para endpoints próprios e só tenta repetir um GET. A CSP diferencia scripts de estilos inline e o frontend usa política de referenciador restrita. O teste de Chrome usa proxy real, Mailpit e PostgreSQL descartáveis.

### Problemas encontrados e decisões

- O cliente JDBC precisou de posição e tipo SQL explícitos para UUID opcional. O esquema Hikari teve de ser alinhado ao esquema Flyway para que as consultas de identidade funcionassem também com as URLs produzidas pelo Testcontainers.
- O Boot adicionou indicador SMTP quando a configuração disponibilizava sender. Um teste do JAR mostrou que isso poderia levar o health a HTTP 503 sem servidor SMTP. O indicador básico ficou dedicado ao processo e banco. A entrega de e-mail passou a ser verificada separadamente.
- Os testes MVC legados continuam verificando o contrato sem filtros no slice. A nova suíte roda a cadeia de filtros real e os adicionais de Actuator, cookies e migração são exercitados no JAR.
- O tipo TypeScript de Web Locks representava o valor assíncrono como promessa aninhada na inferência. O helper assíncrono achata o retorno sem alterar o bloqueio.
- Permanecem limites de produção em retenção de histórico, SMTP provisionado, configuração do proxy, medição de Argon2 e latência de enumeração. O risco npm da árvore de desenvolvimento continua no [ADR 0005](adr/0005-seguranca-dependencias-npm.md).

### Perguntas e respostas de formação

- **Por que a versão da credencial é verificada após o hash?** Argon2 pode rodar enquanto outra requisição redefine a senha. O lock e a comparação da versão impedem a autenticação tardia com uma leitura antiga sem manter a trava durante o hash.
- **Onde a concorrência de refresh é serializada?** Na linha da sessão. O consumo condicional dentro da transação garante que apenas um refresh gere sucessor. O índice parcial reforça a unicidade.
- **Qual erro transacional pode anular uma revogação por replay?** Lançar a exceção HTTP dentro da transação e provocar rollback. O serviço retorna um resultado vazio após registrar revogação e o controlador emite a resposta quando o commit já ocorreu.
- **Por que JWT revogado não some de todas as rotas?** Onde o servidor verifica apenas a assinatura e o prazo, continua aceitando o JWT até expirar. Rotas sensíveis consultam a sessão para invalidar imediatamente o acesso.
- **Por que o cookie CSRF é separado do refresh?** A SPA precisa ler o token CSRF e ecoá-lo no cabeçalho. O segredo de refresh precisa continuar inacessível ao JavaScript e por isso é HttpOnly.
- **Por que não repetir automaticamente uma mutação após HTTP 401?** O cliente pode não saber em qual etapa a falha ocorreu. Repetir uma operação que altera estado pode executar a ação duas vezes. Um GET idempotente pode ser tentado uma vez após renovar.
- **O que acontece se a resposta de rotação for perdida?** O token anterior já pode estar consumido e o navegador talvez não tenha recebido o sucessor. A política estrita evita retransmitir o token antigo automaticamente e pode exigir novo login.
- **Por que a API de cadastro responde antes do envio?** SMTP e disponibilidade da conta podem alterar tempo e resultado de envio. A fila torna o contrato público uniforme e permite repetir a solicitação quando houver falha de entrega.
- **Qual o benefício de separar testes de esquema vazio e atualização?** O primeiro confirma a criação a partir de zero. O segundo confirma que os checksums e o histórico anterior sobrevivem à V2.
- **Por que não colocar cargo empresarial em `users`?** Um usuário pode ter permissões distintas por empresa. O vínculo empresarial expressa essa relação e mantém a identidade individual reutilizável.

### Evidências da execução da Fase 02

| Verificação | Resultado observado |
|---|---|
| `./mvnw -B -ntp -Dmaven.repo.local=/tmp/licitahub-maven verify` com Docker Desktop | `BUILD SUCCESS`. Surefire 23 e Failsafe 1, sem falhas ou ignorados. Inclui 13 cenários de identidade e regressões da fundação. |
| `npm test -- --watch=false` e `npm run test:toolchain` | 12 testes Angular e 3 de ferramental passaram. |
| `npm run build` e `npm run build -- --configuration development` | Ambos concluíram. O bundle inicial otimizado reportou 283,84 kB, com estimativa de 77,07 kB de transferência. |
| `bash frontend/tools/verify-auth-browser.sh` | Chrome percorreu cadastro, verificação SMTP local, login incorreto e correto, reload com rotação, logout, recuperação, novo login e alteração de senha. Confirmou HttpOnly e ausência de persistência em Web Storage. O PostgreSQL registrou V1 e V2 com sucesso e os eventos esperados. |
| `npm audit` e `npm audit --omit=dev` | Uma entrada alta na árvore completa, `tar@7.5.24`, e zero entradas na árvore de produção. Lockfile da Fase 01 preservado. |

A verificação de prontidão fez tentativas HTTP enquanto o Spring subia e confirmou `UP`. Uma tentativa inicial do teste no Chrome encontrou uma corrida no próprio teste ao consultar o DOM antes de o reload substituir a página. O script agora aguarda a troca de contexto e verifica a mudança do cookie de refresh. A execução final passou. O teste usa exclusivamente contêineres descartáveis e não alterou o volume de desenvolvimento.

O diário acumula 21 perguntas e respostas técnicas. Dez foram introduzidas na Fase 02. A fase aguarda a auditoria e a validação manual do desenvolvedor.

## 10. Consolidação técnica da Fase 02

A revisão encontrou quatro causas principais. O contador compartilhado era cobrado antes de validar a origem. Uma aba podia agir com um contexto antigo após esperar pelo Web Lock. Respostas tardias também podiam limpar um cookie que já representava outra sessão. Reenvios invalidavam imediatamente links válidos, e a normalização alterava a caixa da parte local do endereço entregue ao SMTP.

`AuthRateLimiter` aplica primeiro cotas específicas e depois a compartilhada por ação. `AuthSession` coordena operações em Web Locks e verifica uma geração compartilhada não sensível. `auth-http.ts` descarta respostas de outro contexto. `AuthController` e `SessionService` conferem o vínculo entre o cookie e a sessão esperada e deixam revogações persistidas prevalecerem sobre a ordem dos cabeçalhos. `AccountService` limita emissão concorrente de desafios e preserva links ativos. O domínio do e-mail é convertido para minúsculas e a parte local é preservada.

A gravação de um evento de replay possui FKs para sessão e usuário. Embora o serviço de refresh só bloqueie explicitamente a sessão, a FK adquire uma trava de chave no usuário. A trava explícita do usuário mudou para `FOR NO KEY UPDATE`, compatível com a FK de chave e ainda exclusiva para operações concorrentes de credencial. Isso evita que o vínculo do evento crie uma inversão entre usuário e sessão. A regressão mantém a trava do usuário em uma transação enquanto o replay é processado por outra. Outro teste injeta falha na gravação do evento, verifica rollback e confirma que um replay posterior pode revogar a sessão.

`ApiProblems` centraliza os detalhes públicos usados no Advice e nos filtros. A primeira rodada expôs dois erros nessa extração. O slice MVC não carregava o novo componente como bean e o tipo padrão do Problem Detail podia ser nulo na serialização direta. O helper passou a receber o mapper nos filtros e a definir o tipo explicitamente. A dependência `spring-security-test` foi removida após conferir a ausência de referências. A suíte continua usando a cadeia real do Spring Security em MockMvc. V1, V2 e lockfile npm foram preservados.

O Outbox PostgreSQL é uma proposta. A fila SMTP implementada continua volátil, e nenhuma alteração de infraestrutura ou de retenção foi aplicada. [ADR da consolidação](adr/0011-concorrencia-e-normalizacao-identity.md) · [ADR do Outbox proposto](adr/0012-outbox-email-proposta.md)

### Perguntas e respostas técnicas da consolidação

- **Por que uma condição de corrida pode existir mesmo com JavaScript em uma thread?** Cada aba tem um executor próprio e compartilha o cookie. No mesmo executor, uma pausa para esperar HTTP também permite que outra operação altere o estado lógico. O interleaving depende da fila e da ordem de conclusão.
- **Qual é a diferença entre thread safety e consistência entre abas?** Thread safety protege um objeto dentro de seu domínio de execução. O Web Lock coordena abas que cooperam na origem, e o PostgreSQL coordena processos e instâncias do servidor.
- **Por que Web Locks não resolve sozinho a troca de conta?** Um lock serializa a execução, mas não carrega a expectativa que estava válida ao enfileirar a operação. AuthSession guarda a geração e revalida a expectativa quando obtém o lock e depois da resposta.
- **O que o BroadcastChannel garante no LicitaHub?** Ele notifica outras abas rapidamente, sem transportar credenciais. O leitor consulta o marcador compartilhado para decidir se ainda está na mesma geração, inclusive antes de a notificação chegar.
- **Por que uma cota compartilhada é cobrada depois da cota específica?** Tráfego que já excedeu a origem ou o identificador não deve gastar a capacidade dos outros. As cotas por ação também limitam impacto cruzado entre login e refresh.
- **O que torna o logout repetível?** Para a mesma família, operações repetidas alcançam o mesmo estado revogado. O cookie segue como credencial, e o identificador esperado só impede que um contexto antigo aja sobre um cookie diferente.
- **Por que a FK pode participar de um deadlock mesmo sem outra consulta explícita de usuário?** A inserção do evento protege a chave referenciada. Um bloqueio de atualização que conflita com essa proteção cria uma dependência de espera. O lock sem mudança de chave mantém a exclusão necessária entre escritores e permite a proteção da FK.
- **Qual relação existe entre rollback e revogação?** A revogação e seu evento devem confirmar juntos. O teste injeta falha e verifica que o estado não fica parcialmente alterado, e que uma nova transação consegue revogar a família.
- **Qual problema o Transactional Outbox resolve e o que ele deixa em aberto?** Ele torna atômica a gravação do desafio e do trabalho de entrega. O servidor SMTP continua externo à transação, então o recebimento ainda pode ser incerto ou duplicado.
- **Por que at-least-once pode duplicar uma mensagem?** O processador pode cair depois de o SMTP aceitar e antes de persistir o sucesso. A concessão expira, outro worker tenta novamente e o mesmo link pode chegar duas vezes.
- **Qual a finalidade do backoff exponencial com jitter?** A espera cresce após falhas transitórias e a variação evita que trabalhos voltem em bloco. Teto, tentativas e validade do desafio limitam reenvios.
- **Por que preservar a parte local do e-mail?** A semântica da caixa postal pertence ao domínio destinatário. Alterar a grafia ou remover aliases poderia escolher outra caixa. O LicitaHub normaliza apenas a caixa do domínio.

### Evidências de consolidação

| Verificação reexecutada | Resultado |
|---|---|
| `./mvnw -B -ntp -Dmaven.repo.local=/tmp/licitahub-maven clean verify` | `BUILD SUCCESS`. Surefire 30 e Failsafe 1, sem falhas, erros ou ignorados. A integração de identidade cobre 20 cenários, incluindo replay, rollback e logout concorrente. |
| `npm test -- --watch=false` e `npm run test:toolchain` | 17 testes Angular e três de ferramental passaram. |
| `npm run build` e `npm run build -- --configuration development` | Ambos concluídos. |
| `bash frontend/tools/verify-auth-browser.sh` | Chrome com duas abas confirmou reidratação simultânea, isolamento quando a outra aba entrou com outra conta, logout, recuperação, alteração de senha e revogação da sessão atual. PostgreSQL descartável registrou V1 e V2 bem-sucedidas. |
| `npm audit` e `npm audit --omit=dev` | Uma entrada alta continua para `tar@7.5.24` na árvore completa, zero na de produção. O lockfile foi preservado. |
| `docker compose --profile mail config --quiet` e `git diff --check` | Ambos passaram. Os testes não usaram o volume local existente. |

A contagem passou de 39 para 51 testes de suíte, com uma jornada de navegador antes e depois. O diário acumula 33 perguntas e respostas. A consolidação aguarda validação manual e autorização explícita para commit.

## 11. Ajuste da política de comprimento de senha

A decisão de produto reduziu o mínimo de 15 para 8 unidades UTF-16 e preservou o teto de 128. A validação vale nas operações que definem senha. Os DTOs compartilham as constantes de limite no servidor. Os formulários e as mensagens do Angular compartilham os limites da interface. Naquele ajuste, cadastro e recuperação pediam somente e-mail. A decisão posterior de cadastro tradicional, registrada na seção 12 e no ADR 0014, agora solicita senha e confirmação. Argon2id, parâmetros, verificação de e-mail, CSRF, limitação e sessões foram preservados. Nenhuma senha existente precisou de ajuste ou rehash.

`clean verify` passou com 35 testes Java, incluindo quatro casos parametrizados para 7, 8, 128 e 129. O navegador confirmou ativação com 8 e redefinição e login com uma senha de 128 caracteres multibyte. A suíte Angular passou com 22 testes, incluindo as telas e os limites. O build de produção passou. Os testes de banco e navegador usaram contêineres descartáveis.

### Perguntas e respostas

- **Por que conferir comprimento no cliente e no servidor?** O Angular dá retorno imediato no formulário. O Spring aplica a regra aos contratos reais mesmo quando o cliente é contornado.
- **Como se verifica que o hash considera toda a senha?** O teste faz login com uma senha multibyte de 128 unidades e rejeita outra que difere somente no último caractere. Um truncamento que ignorasse o final faria o segundo login passar.
- **Argon2id compensa reduzir o mínimo para oito?** Argon2id aumenta o custo de cada tentativa de adivinhação offline. A redução ainda torna possível escolher senhas mais fáceis de adivinhar. MFA, planejado no roadmap, reduz a dependência de um único segredo.

[ADR da decisão de produto](adr/0013-politica-de-comprimento-de-senha.md)

## 12. Cadastro com senha e proteção contra pré-sequestro

A decisão de produto substituiu o cadastro apenas por e-mail por e-mail, senha e confirmação. `AuthController.RegistrationInput` valida formato, limites e correspondência no servidor. `AccountService.register` aplica o `PasswordEncoder` Argon2id e `IdentityRepository.insertPendingUser(email, hash)` tenta inserir o primeiro registro. A constraint única e `ON CONFLICT DO NOTHING` tornam corridas de cadastros idempotentes e não atualizam senhas de contas existentes. O usuário continua `PENDING`; `SessionService.login` não emite sessão nesse estado. Nenhuma migration foi necessária: a V2 já admite hash nulo em pendências antigas e exige hash e e-mail verificado em contas `ACTIVE`.

Depois da gravação da conta, `AccountMail` solicita e entrega o link pela fila limitada de SMTP. O worker não recebe a senha, somente o endereço e a finalidade. No fluxo regular, `POST /email-verifications` exige o token e o cookie HttpOnly de prova emitido no cadastro; o serviço compara seu digest ao registro pendente e preserva o hash Argon2id original. A senha em texto puro transita apenas pelo corpo HTTP e memória de processo, nunca pela base de dados ou logs.

Para pendências anteriores ou confirmações em outro navegador, `/email-verifications/claim` exige o token e uma senha nova escolhida pelo titular. A transação grava Argon2id, ativa a conta, consome o desafio, invalida desafios concorrentes e registra `EMAIL_VERIFICATION_CREDENTIAL_CLAIMED`. Sem a prova da caixa postal, nenhum dos caminhos ativa a conta. O fluxo normal não volta a solicitar a senha; a reivindicação é uma recuperação explícita. Existe risco limitado de contenção temporária e envio abusivo, mitigado pelo rate limiting, tokens com prazo e cotas de reenvio. Uma caixa postal comprometida está fora da capacidade de proteção desta camada.

`POST /email-verification-resends` aceita apenas e-mail e responde de forma uniforme. Só consulta pendências já existentes, não cria registros e não troca hashes. A interface mantém o estado de confirmação, oferece reenvio, mensagens genéricas e alternância acessível da visibilidade de senha. A rota de login usa um campo `password`, e só contas verificadas conseguem autenticar.

### Perguntas e respostas técnicas

- **Por que guardar o hash antes de confirmar o e-mail?** O fluxo de produto pede a senha no cadastro. Argon2id protege o valor desde a primeira persistência, enquanto o estado `PENDING` impede login até a prova do e-mail.
- **Como uma solicitação repetida evita substituir a credencial?** O banco aplica unicidade ao e-mail e a inserção usa `ON CONFLICT DO NOTHING`. A operação de cadastro não executa `UPDATE` na linha existente. A autorização para ativar a credencial pendente depende também de confirmar a senha original.
- **Como a reivindicação evita pré-sequestro?** Um cadastro iniciado por terceiro não consegue ativar senha sem a posse da caixa postal. O titular usa o link para enviar uma nova senha, substituir o hash pendente e invalidar os demais tokens numa transação.
- **Por que manter dois caminhos de confirmação?** O caminho usual prova que o usuário confirma a senha escolhida inicialmente e preserva seu hash. A reivindicação fica explícita para conflito, esquecimento ou pré-cadastro indevido e só altera a senha quando há token de e-mail válido.
- **Como cadastros legados sem hash são finalizados?** A V2 permite `PENDING` com hash nulo. O serviço verifica token e estado sob bloqueio de usuário e só então codifica a primeira senha e ativa. Nenhuma migration ou alteração de dados antigos é necessária.
- **Como a igualdade de senha é garantida quando clientes podem ignorar Angular?** O Angular valida antes do envio para retorno imediato, e `AuthController` compara `password` e `passwordConfirmation` após Bean Validation. A API rejeita o corpo divergente sem inserir a conta.
- **O envio de uma senha a um e-mail de Gmail prova que a caixa existe?** Não. O sistema valida sintaxe e envia pelo SMTP configurado, mas o endereço Gmail usado em testes é fictício e roteado apenas para Mailpit. A confirmação do link é a prova de posse.
- **O que um commit de cadastro garante em relação ao e-mail?** Com V5, conta, token digestado e intenção Outbox são confirmados juntos. O envio posterior pode falhar sem perder o evento; o SMTP continua externo, por isso a entrega não é atômica nem exactly-once.

### Verificações desta alteração

As migrations V1 e V2 foram preservadas. A implementação de prova do navegador acrescentou a migration V4, aditiva e nullable, sem reescrever credenciais. Na validação completa mais recente, `./mvnw -B -ntp -Dmaven.repo.local=/tmp/licitahub-maven clean verify` passou com 50 testes Surefire e um Failsafe, sem falhas ou ignorados; o Testcontainers aplicou V1–V4 em PostgreSQL 17 descartável. `npm test -- --watch=false` passou com 30 testes Angular; `npm run test:toolchain` passou com um teste. Os builds de desenvolvimento e produção do Angular passaram. A jornada Chrome passou cobrindo cadastro, confirmação, contas em abas distintas, rejeição/aceitação de login, sessões, recuperação OTP, alteração e revogação. Os containers da jornada foram descartáveis e removidos ao final.

Na primeira repetição de UI, três testes falharam por seleção do botão e pelo validador de confirmação usar o campo fonte errado no modo de reivindicação. Depois da correção, os 25 testes passaram. A primeira jornada Chrome falhou somente porque o texto esperado estava desatualizado. A asserção foi sincronizada com a mensagem da interface e a repetição completa passou. O primeiro Maven no sandbox foi bloqueado pelo socket Docker; a execução autorizada fora do sandbox conectou ao Docker Desktop. Os avisos de criação de stream FD do ambiente não impediram npm, builds ou testes.

As contas e volumes do ambiente local não foram usados pelos testes. Nenhuma dependência npm ou Java foi adicionada ou alterada. Por isso, a auditoria npm não foi repetida neste ajuste; o risco residual de `tar` segue registrado no ADR 0005.

Para deixar o ambiente disponível, o processo antigo do Spring Boot foi identificado pelo PID, diretório `backend` e portas 8080/8081, encerrado graciosamente e substituído pelo código atual com perfil `dev` e `.env`. O Angular permaneceu ativo na porta 4200. PostgreSQL e Mailpit não foram reiniciados. O Spring validou as migrations existentes e informou schema na versão 2, sem migração nova. Na configuração local, Actuator respondeu `UP`, `/api/v1/status` via proxy respondeu `ok`, CSRF respondeu `204`, `/cadastro` e Mailpit responderam `200`. Há um listener do LicitaHub por porta 4200, 8080 e 8081.

Registro histórico da validação anterior à V5: naquele momento o diário acumulava 42 perguntas e respostas; MFA, templates adicionais e Transactional Outbox ainda estavam planejados. A decisão e implementação posteriores de Outbox/RabbitMQ estão documentadas na seção 14 e nos ADRs 0016–0019.

## 13. Diagnóstico do erro Sass do Angular Material

O usuário reportou `Can't find stylesheet to import` para `@use '@angular/material'`. A primeira inspeção encontrou Material e CDK instalados em `21.2.14`, Sass `1.97.3`, o arquivo `node_modules/@angular/material/_index.scss` presente e as mesmas versões no lockfile. `npm ls` não reportou dependências ausentes e `npm ci --dry-run --ignore-scripts --no-audit --no-fund` terminou com sucesso. O `npm run build` de produção também compilou o Sass sem alterar estilos ou dependências.

Os dois logs `npm ci` locais têm início às 00:35 e 00:37 (America/Campo_Grande). O processo Angular existente começou às 00:41:57, então esses reinstalls precederam a execução atual e não provam que `npm ci` tenha ocorrido com esse servidor ativo. O log preservado da instância antiga não contém o erro Sass exato; contém falhas repetidas de resolução de `./auth-page` embora o arquivo estivesse presente. Esse processo já estava em execução desde a madrugada e conservava um grafo/cache incremental obsoleto. Após encerrá-lo graciosamente, a nova instância do Angular anunciou reotimização do pré-bundle e compilou. A compilação limpa e o DOM real de `/cadastro` confirmaram Material e os campos `email`, `password` e `passwordConfirmation`. Portanto, a causa operacional confirmada foi o estado obsoleto do servidor Angular, não corrupção demonstrada de `package-lock.json` nem ausência persistente do Material.

`ng serve` agora está ativo uma única vez na porta 4200. O Spring Boot também foi reiniciado uma única vez, usando o perfil `dev`; Flyway validou o schema existente na versão 2. PostgreSQL, Mailpit, volume e dados permaneceram ativos e intactos. Actuator respondeu `UP`, `/api/v1/status` pelo proxy respondeu `ok`, CSRF respondeu `204`, a página de cadastro respondeu `200` e o Chrome confirmou na tela os três campos solicitados. Nenhum código da aplicação, dependência, lockfile ou estilo foi modificado nesta correção. Para evitar repetição, sempre pare o Angular antes de `npm ci`; após alterações em dependências ou erros de resolução que persistam, reinicie `ng serve`. O roteiro foi registrado em [ambiente de desenvolvimento](07-ambiente-de-desenvolvimento.md).

### Preparação do SMTP Brevo local e auditoria do OTP

Na preparação inicial, `.env` recebeu `smtp-relay.brevo.com:587`, autenticação, STARTTLS obrigatório e chave local. A validação final carregou o `.env` sem imprimir valores; o processo Spring iniciou em `dev` com `SPRING_MAIL_TEST_CONNECTION=true`, e o serviço levantou normalmente, confirmando o teste de conexão do `JavaMailSender` configurado. Um teste explícito de protocolo confirmou TLS com verificação de certificado e autenticação SMTP. Uma primeira tentativa de envio usando um endereço de envelope malformado no script Python foi recusada com SMTP 501 antes da transmissão; não foi defeito do Brevo nem do LicitaHub. Com o envelope corrigido, o servidor aceitou o remetente e aceitou a mensagem técnica neutra dirigida ao Gmail autorizado. O aceite SMTP não prova entrega na caixa, nem confirma eventual substituição do remetente ou alinhamento DKIM/DMARC. A confirmação visual no Gmail permanece pendente.

O OTP está implementado conforme ADR 0015: V3 persiste desafios, autorizações e cotas cumulativas; HMAC usa segredo externo, e a UI separa digitação do código e troca de senha. Mailpit confirmou a jornada automatizada. O envio externo de e-mail de teste foi aceito pelo relay, sem alegar recebimento na caixa. A migration V4 protege o cadastro contra pré-sequestro: confirmação comum exige o cookie HttpOnly de prova de navegador; reivindicação de contas antigas/outro navegador solicita senha definida pelo titular. A conta anteriormente reportada permanece `PENDING`, sem `email_verified_at` e sem hash de senha, conforme consulta somente leitura; portanto, o login a rejeitou pelo fluxo previsto. Nenhum estado, hash ou dado dessa conta foi alterado manualmente. O fluxo de reivindicação oferece a conclusão segura após a abertura do link.

Registro histórico da validação anterior à V5: foram 50 testes Surefire + 1 Failsafe, 31 testes Angular, um teste de toolchain, builds dev/prod, migrações V1–V4 em Testcontainers e jornada Chrome. A execução local aplicou V3/V4; as contagens foram 4 usuários, 1 sessão, 4 account tokens e 15 eventos. A consolidação atual, com V5 e RabbitMQ, está registrada abaixo.

O roteiro Chrome primeiro falhou ao selecionar, por posição fixa, um link da primeira conta combinado com o cookie da segunda; o backend rejeitou corretamente a combinação. O Mailpit retorna mensagens mais novas primeiro. O teste foi corrigido para selecionar link/OTP por destinatário e assunto; a jornada integral passou. Risco `tar` de desenvolvimento continua pendente conforme ADR 0005; nenhuma dependência npm foi alterada nesta rodada. Segredos SMTP anteriormente expostos ainda precisam ser rotacionados antes de produção.

### Perguntas e respostas desta validação

- **Por que a conta anteriormente relatada era rejeitada no login?** A consulta somente leitura mostrou estado `PENDING`, sem confirmação de e-mail e sem hash de senha. O login exige estado ativo, e um desafio de confirmação válido precisa ser usado no caminho de reivindicação para o titular escolher uma senha. Não houve alteração direta no banco.
- **Como V4 protege um cadastro pré-sequestrado sem pedir a senha novamente no fluxo normal?** A aplicação armazena apenas o digest da prova aleatória criada no navegador inicial e entrega a prova em cookie HttpOnly. A confirmação comum precisa do link e desse cookie; em navegador diferente, o dono da caixa usa o fluxo separado de reivindicação e define a senha.
- **O que o resultado SMTP prova?** TLS com validação de certificado e SMTP AUTH foram aceitos; o relay aceitou a mensagem neutra destinada ao Gmail. O aceite SMTP não é confirmação de entrega, não prova a substituição automática do remetente e não valida SPF/DKIM/DMARC no domínio Gmail.
- **Por que o smoke test escolhe mensagens pelo destinatário?** A API do Mailpit entrega mensagens da mais recente para a mais antiga. Índices fixos podem casar um token de uma conta com o cookie de outra. O teste agora localiza a mensagem pelo endereço destinatário (e, para OTP, também pelo assunto), reproduzindo corretamente o contexto de cada conta.
- **Como interpretar a migração local da V2 para V4?** Flyway validou as migrations e aplicou V3 e V4 sem editar V1/V2. As contagens agregadas de usuários, sessões, account tokens e eventos permaneceram iguais antes e depois; V4 adiciona uma coluna nullable e não recrava nem altera senhas existentes.

[ADR de cadastro tradicional e anti-pré-sequestro](adr/0014-cadastro-e-prevencao-de-pre-sequestro.md)

## 14. RabbitMQ, Outbox transacional e reenvio

### Diagnóstico com evidência

Antes da correção, o perfil `dev` recebia `AUTH_SMTP_HOST` e `AUTH_SMTP_PORT` do `.env`. A inspeção local confirmou que o host selecionado era o relay Brevo e a porta configurada era 587; Mailpit estava apenas executando em container separado. Portanto, ausência de mensagens na interface Mailpit era explicada pela configuração ativa apontar para Brevo, não Mailpit. Isso não prova se o primeiro e-mail chegou ou foi rejeitado no Gmail: não havia log/transação Brevo preservado que associasse a solicitação anterior a uma entrega final. A autenticação/aceitação SMTP já confirmada em teste anterior comprova somente handoff ao relay.

O código anterior ainda apresentava um risco estrutural independente: `AccountMail` mantinha uma fila Java volátil e recebia trabalho depois da resposta/commit. Encerramento do processo, fila cheia ou falha do provider podiam impedir ou perder o envio; o log da fila cheia era genérico. Nenhuma evidência disponível aponta qual desses cenários ocorreu no primeiro cadastro. A V5 removeu essa dependência volátil.

O botão de confirmação anterior já tinha `type="button"` e não estava dentro do formulário. O handler não chamava `window.location.reload`, `Router.navigate` nem submit nativo; ele apenas mostrava estado ocupado e alterava a mensagem de sucesso. Assim, não foi possível comprovar uma recarga de documento no código. A causa provável da aparência de atualização era a mudança reativa da mensagem/estado da tela, mas isso é hipótese. A nova interface mantém a mesma view, informa checagem de spam e desabilita o botão por 60 segundos; os testes verificam mesmo URL e instância do componente, cooldown e clique duplicado.

### Implementação e fluxo

`AccountService.register` agora é transacional: insere a conta pendente com Argon2id/prova, token de e-mail digestado e evento V5 com payload cifrado. Reenvio cria desafio/evento apenas sob lock do usuário se o cooldown terminou. `PasswordRecoveryService.request` persiste HMAC do OTP e evento cifrado junto ao desafio. Reset e alteração normal de senha incluem o aviso no mesmo commit da troca/revogação. `IdentityNotificationPort` mantém a fronteira entre `identity` e `notifications`.

`NotificationOutboxPublisher` seleciona lotes com `FOR UPDATE SKIP LOCKED`, lease de publicação e publisher confirm correlacionado com retorno obrigatório. Só atualiza `PUBLISHED` após ACK positivo e roteamento; NACK/timeout vai a retry com backoff. Se o broker não estiver disponível após o commit, cadastro continua confirmado e a Outbox tenta novamente. Mensagens Rabbit duráveis/persistentes contêm apenas o UUID; as filas ficam em exchange v1 e DLX separadas.

`NotificationConsumer` usa manual ACK. Antes de SMTP, recupera o registro e `IdentityNotificationEligibility` trava a conta, confere estado/token/código/expiração e segura esse lock durante a chamada limitada ao SMTP. Reenvio, confirmação ou troca de senha concorrente aguarda; a mensagem não passa pela checagem após ter sido invalidada. A janela de lock acompanha os timeouts SMTP configurados (3 segundos em dev, 5 segundos em produção por operação). Um evento inelegível vai para `CANCELLED` sem SMTP. Sucesso limpa payload e persiste `DELIVERED` antes do ACK. Duplicatas terminais são ACK sem reenvio.

O payload de e-mail/link/OTP fica cifrado por AES-256-GCM com nonce aleatório, tag de 128 bits e AAD vinculada ao id/tipo/referência. `AUTH_OUTBOX_ENCRYPTION_KEY` é Base64 de 32 bytes, fornecido fora do banco, diferente de HMAC, JWT e SMTP. A fila nunca transporta senha, segredo ou endereço e a rotina não registra exception message do broker/provider. No fim, o ciphertext é apagado; metadados de entregues/cancelados retêm 30 dias e falhas terminais 90. A DLQ contém somente UUIDs, limite 10.000 e TTL 14 dias.

### Retentativas, concorrência e entrega

Publisher/consumer aplicam no máximo seis tentativas, backoff 10/20/40/80/160 segundos até teto de 300 segundos, e respeitam a expiração dos tokens. SMTP 4xx é temporário e 5xx, autenticação ou preparação é permanente; erro desconhecido recebe retry limitado. Mensagem inválida e falha permanente são rejeitadas sem requeue para a DLQ. Leases vencidas e publicação sem transição após dois minutos voltam à Outbox; o teto evita ciclos infinitos. A falha SMTP de teste comprova estado `RETRY` sem logar o código ou detalhe privado do provider.

O contrato é pelo menos uma vez. Se o relay aceitar uma mensagem e a aplicação cair antes de persistir `DELIVERED`, a recuperação pode entregar duplicata. SMTP não oferece idempotência universal; links e OTP continuam de uso único, mas o usuário pode receber duplicatas. Aceite do relay não equivale a entrega final ou Inbox. O plano gratuito do Brevo requer controle de tentativas para não gerar tráfego indiscriminado.

### Alternativas e trade-offs

- `@TransactionalEventListener(AFTER_COMMIT)` e `ExecutorService`: menos componentes, porém volátil após commit; descartado.
- SMTP dentro do request: aumenta latência e vincula sucesso do cadastro ao relay; descartado.
- Kafka/Redis/microserviço: custo/complexidade sem necessidade comprovada; descartados.
- Worker somente por polling no PostgreSQL: durável e tecnicamente possível, mas a fila, ACK e DLQ seriam implementados manualmente; RabbitMQ escolhido por ser tecnologia explicitamente aprovada.
- O envio SMTP ocorre enquanto o consumidor segura lock da conta para impedir corrida em que o reenvio invalida o desafio entre a validação e o handoff. É uma escolha deliberada com custo de retenção breve do lock; os timeouts são limitados e devem ser calibrados com métricas antes da produção.

### Arquivos, falhas e limites

- `V5__transactional_notification_outbox.sql`: tabela, constraints, índices e estados processáveis.
- `IdentityNotificationPort`, `NotificationEligibility`, `IdentityNotificationEligibility`: fronteira e verificação de atualidade sob lock.
- `NotificationOutboxWriter`, `OutboxCrypto`, `NotificationOutboxStore`: persistência atômica, AEAD, leases, retry e retenção.
- `NotificationTopology`, `NotificationOutboxPublisher`, `NotificationConsumer`, `NotificationEmailSender`: exchanges/filas, confirm, manual ACK, envio e templates.
- `docker-compose.yml`, `application*.yml`, `.env.example`: Rabbit, portas loopback, perfis e segredos externos.
- `AuthPage` e seu template: cooldown e prevenção de submit/reload; `auth-browser-smoke.mjs`: confirma permanência no documento; `verify-auth-browser.sh`: PostgreSQL/Rabbit/Mailpit descartáveis.

A chave não possui `key_id` nem key ring; para rotacioná-la antes de produção é necessário drenar evento pendente ou implementar versionamento. DLQ é limitada e precisa de monitoramento/alerta e procedimento controlado de replay futuro. Não há dashboard operacional nem métrica de entrega final. A retenção não controla cópias em backups. Não foi enviado novo e-mail real nesta rodada; a configuração Brevo foi previamente autenticada, e nova homologação manual pode validar o fluxo no Mailpit sem consumir cota do provedor.

### Perguntas e respostas — Outbox e RabbitMQ

- **Por que guardar o evento na mesma transação da conta?** Se a conta commitasse sem evento, nenhum reprocessamento saberia que deveria criar o e-mail. Na V5, rollback da conta remove a intenção; commit preserva as duas.
- **Quando o publicador pode marcar `PUBLISHED`?** Somente depois de publisher confirm positivo e sem retorno de mensagem não roteada. Em NACK/timeout o evento permanece recuperável.
- **Como várias instâncias evitam pegar a mesma linha pendente?** A seleção em lote usa `FOR UPDATE SKIP LOCKED`; cada worker marca lease no commit antes de publicar fora da transação.
- **Por que a mensagem Rabbit contém UUID e não OTP/link?** O banco é a fonte dos dados de entrega e mantém o conteúdo com AEAD. A fila e DLQ só precisam apontar para um evento; uma cópia no broker não carrega o segredo reutilizável.
- **Como o AES-GCM detecta adulteração?** A tag autenticada valida ciphertext e AAD. Como id, tipo e referência fazem parte da AAD, mover payload para outro evento ou finalidade falha na abertura.
- **O que significa at-least-once neste fluxo?** O evento volta a ser tentado até sucesso, expiração ou limite; pode ser entregue mais de uma vez se o processo cair depois do SMTP aceitar e antes da confirmação PostgreSQL.
- **Por que não usar retry imediato do Rabbit?** Requeue imediato pode criar ciclo quente. A Outbox mantém o tempo de backoff e máximo de tentativas em uma única fonte durável; a DLQ recebe itens que não devem ser repetidos sem análise.
- **Como o cooldown mantém privacidade e sincroniza abas?** O servidor serializa reenvio com lock e devolve resposta `202`/`Retry-After` uniforme. O cliente mantém timestamp não sensível e o sincroniza entre abas; nenhum e-mail é salvo como token, e a cota backend é a autoridade.
- **Por que segurar lock de usuário durante SMTP?** Impede que confirmação/reenvio invalide o desafio depois da última consulta de elegibilidade mas antes do handoff ao relay. O custo é bloquear operações da mesma conta pelo tempo limitado do SMTP.
- **O que Mailpit ausente prova?** O `.env` ativo aponta para Brevo, portanto Mailpit não recebe tráfego nesse perfil. Sem evidência transacional do provedor, não se conclui se uma tentativa histórica chegou à caixa final.

A quantidade acumulada de perguntas e respostas do diário é **64**.

### Registro final do PROMPT 023-A

**Diagnóstico baseado em evidências.** O sender da configuração local `.env` aponta ao Brevo; portanto, mensagens desse backend não aparecem no Mailpit. O container Mailpit que já estava em execução foi preservado e a porta SMTP efetivamente publicada é `587` para a porta interna `1025`, embora a configuração Compose atual use `MAILPIT_SMTP_PORT=1025` na próxima criação. A configuração atual do Spring continua apontando ao Brevo. A ausência de uma mensagem histórica específica na caixa Gmail não pode ser atribuída com certeza a uma causa sem logs transacionais do Brevo. A implementação anterior mantinha trabalho pós-commit em memória, que poderia perder tarefas em encerramento/fila cheia; isso era um risco demonstrável e foi removido pela Outbox V5. O teste de navegador comprovou que o botão de reenvio não substitui o documento nem navega: a URL e `performance.timeOrigin` permanecem estáveis; a impressão de recarga não foi reproduzida como reload do browser.

**Correção de dependência AMQP.** A primeira integração falhou no contexto porque o starter `spring-boot-starter-amqp-rabbitmq` selecionava a implementação nativa AMQP 1.0 e não criava `RabbitTemplate`. Foi substituído por `spring-boot-starter-rabbitmq`, que fornece Spring AMQP clássico 0.9.1, `RabbitTemplate` e listener containers compatíveis com o desenho autorizado. O BOM Spring Boot 4.2.0 gerencia a versão. O listener, publisher confirms correlacionados, ACK manual e Rabbit Testcontainers iniciaram com sucesso.

**Consolidação dos testes.** `./mvnw clean verify` terminou em `BUILD SUCCESS`: 57 testes Surefire (42 `AuthIntegrationTest`, 3 `NotificationOutboxUnitTest`, 3 migração/PostgreSQL e 9 distribuídos entre criptografia, profiles, erros e contratos web) e 1 `PackagedJarIT`, zero falhas/erros/ignorados. O Testcontainers usou PostgreSQL 17.12 e RabbitMQ 4.2.9; V1–V5 foram aplicadas no banco descartável. A jornada automatizada Chrome completa passou após corrigir duas expectativas obsoletas do script (chaves não sensíveis de cooldown e texto de sucesso), sem enfraquecer as verificações de ausência de tokens no armazenamento do browser. Frontend: 31 testes, toolchain 1 teste, builds Angular dev/prod aprovados. `npm audit` reporta 1 vulnerabilidade alta dev-only em `tar@7.5.24`, transitiva de Angular CLI → pacote/node-gyp; `npm audit --omit=dev` não reporta vulnerabilidades. Nenhum override ou lockfile foi alterado nesta rodada. O host iniciou SMTP STARTTLS com verificação TLS e a autenticação Brevo foi aceita em probe sem `MAIL FROM` ou envio de mensagem.

**Infraestrutura local e dados.** A migration Flyway V5 foi aplicada ao PostgreSQL local, que passou de V4 para V5. Agregados antes/depois: 4 usuários, 1 sessão, 6 tokens de conta; a nova tabela Outbox permaneceu sem eventos no momento da verificação. Nenhum usuário, sessão, token ou volume foi removido. PostgreSQL 17.12 e Mailpit permaneceram ativos; RabbitMQ 4.2.9 foi iniciado com volume persistente `rabbitmq-data` e healthcheck saudável. Há exchange durável `licitahub.notifications.v1`, exchange DLX, fila `licitahub.notifications.email.v1` e DLQ `licitahub.notifications.email.dlq.v1`, ambas duráveis e vazias. O console de gestão é publicado apenas em loopback, porta 15672. Angular e Spring iniciaram nas portas 4200, 8080/8081. A API responde CSRF 204 e sessão protegida sem autenticação 401; Actuator 200/UP; páginas Angular e Mailpit 200.

**SMTP e homologação.** O teste de STARTTLS/autenticação confirmou a credencial local Brevo sem enviar mensagem. A jornada de Chrome usou somente Mailpit efêmero. Assim, não há evidência de nova aceitação de mensagem pelo Brevo nem de entrega à caixa Gmail nesta rodada; o desenvolvedor deve validar um novo cadastro e a chegada da confirmação. O conteúdo enviado ao Mailpit não é prova de entrega externa. Mailpit permanece disponível em `http://localhost:8025`; o container preservado publica SMTP em `127.0.0.1:587`. Para selecionar Mailpit, ajuste temporariamente `AUTH_SMTP_HOST=127.0.0.1`, `AUTH_SMTP_PORT=587` neste container já existente e desative auth/STARTTLS; o `.env` atual permanece configurado para Brevo.

O risco residual de `tar` está mantido no ADR 0005: severidade alta, dependência de desenvolvimento, sem impacto na árvore de produção nesta auditoria. Outbox usa entrega pelo menos uma vez; SMTP pode duplicar após aceitação seguida de falha antes de persistir `DELIVERED`. A chave AEAD única não tem `key_id`, DLQ ainda não tem alerta/replay operacional e RabbitMQ local é nó único. Não foi realizado commit/push nem iniciada a Fase 03. A Fase 02 aguarda validação funcional manual do desenvolvedor.

### Consolidação PNCP — 05/12/2026

Sincronização V10 agora usa fila RabbitMQ, checkpoints por página (máximo documentado de 500), upsert idempotente, lease/rate gate global e retry limitado. A busca Angular consulta PostgreSQL e mostra o estado; o App Shell passou a lazy load, reduzindo o bundle inicial de 515,65 kB para 317,73 kB. `./mvnw verify` passou com 75 testes Surefire e 1 Failsafe; Angular passou 46 testes e build de produção. A consulta real única, limitada a modalidade 6/UF MS/página 1, recebeu HTTP 503, sem importação real. No ambiente local V10 foi aplicada sem limpar dados ou reiniciar containers; Backend, Angular, PostgreSQL, RabbitMQ e Mailpit ficaram ativos. O orçamento de estilo do componente PNCP ainda gera aviso de 4,55 kB contra 4 kB.

### PROMPT 027 — Monitoramento — 05/12/2026

V11 adiciona perfis, correspondências, notificações e fila de avaliação. O motor determinístico explica critérios atendidos, eliminatórios e dados ausentes; termos desejáveis contribuem proporcionalmente. Jobs de contratação usam identificador da contratação + SHA-256 da revisão PNCP para deduplicação. Reavaliação por edição fica limitada a 200 contratações abertas. Notificações internas persistem por workspace; e-mails imediatos e resumos usam a Outbox existente. Na homologação, foi corrigida uma condição SQL `EXISTS` sem parêntese de fechamento, que impedia a elegibilidade dos e-mails de monitoramento. Jornada headless com fixtures isoladas passou para perfis, notificações/Mailpit e isolamento pessoal/empresarial; backend `verify`: 82 testes + 1 teste do JAR; Angular: 50 testes. Bundle de produção: 318,76 kB; estilos PNCP (4,55 kB) e monitoramento (4,95 kB) seguem acima do orçamento individual de 4 kB, sem inflar o limite. Consulta real limitada ao endpoint oficial recebeu HTTP 400 com página abaixo do mínimo aceito; repetida com tamanho 10, expirou após 20 s sem resposta, portanto não houve sincronização governamental real. Homologação local: migrations até V11; serviços Docker saudáveis.

### PROMPT 028 — Oportunidades — 05/12/2026

V12 adiciona oportunidades por workspace; V13 preserva a contratação PNCP de origem quando uma simulação é derivada do catálogo. O módulo inclui deduplicação por contratação/item e simulação, histórico, lembretes internos com dedupe, Kanban com versão otimista, arquivo/restauração e ordenação/paginação em tabela. `./mvnw verify` passou com 89 testes Surefire e 1 `PackagedJarIT`; Angular passou 52 testes e build de produção (bundle inicial 320,47 kB; módulo de oportunidades lazy-loaded com 101,34 kB). A migration V13 foi aplicada no banco dev preservando dados. API/Actuator/Angular responderam HTTP 200; CSRF HTTP 204. A ferramenta de navegador desta sessão não disponibilizou superfície visual; a validação manual do desenvolvedor segue pendente.

### PROMPT 029 — Gestão documental — 05/12/2026

V14 adiciona metadados/versionamento privado, checklists por oportunidade, preferências e alertas deduplicados. Upload aceita PDF/PNG/JPEG até 10 MiB, fora do webroot, com validação de assinatura e checksum SHA-256. Sem antivírus ativo, os arquivos permanecem `NOT_SCANNED`. Datas de vencimento usam o fuso civil configurado. Testes do módulo: três integrações PostgreSQL e teste unitário de falha de armazenamento passaram antes do último ajuste de defaults; Angular passou 56 testes. Build de produção Angular: 320,75 kB iniciais (<500 kB). `mvn verify` não concluiu: a chamada Docker de start do Testcontainers bloqueou; testes unitários selecionados passaram 19/19. V14 validada em PostgreSQL descartável. Serviços e volumes do desenvolvedor foram preservados; API e Mailpit não responderam aos probes locais nesta sessão.

### PROMPT 031-A — Homologação complementar de contratos — 06/12/2026

Chrome headless concluiu o fluxo contratual em banco descartável: entrega parcial e atualização física, faturamento, pagamento parcial, estorno, aditivo confirmado com valor e vigência, obrigação concluída, vínculo documental e persistência após reabrir o detalhe. A falha inicial de valores zerados era do adaptador CDP: eventos sintéticos alteravam o DOM sem atualizar `NgModel`; o helper agora sincroniza o modelo Angular somente na automação. A homologação também encontrou locale `pt-BR` não registrado na página de contratos, corrigido conforme o padrão das páginas existentes. Concorrência de pagamentos, entregas e aditivos é coberta por locks no contrato e testes de integração; V16 permanece aplicada no banco local.
## PROMPT 032 — Agenda e tarefas

Foi adicionada a migration incremental V17 e o módulo `agenda`, com escopo pessoal/empresarial validado no backend, histórico, subtarefas, recorrência virtual, calendário com fuso configurável, prazos derivados e lembretes idempotentes na inbox/Outbox. Recorrências mensais preservam o dia âncora e ajustam meses curtos; somente status de ocorrências alteradas é persistido. A interface Angular é lazy e oferece calendário mensal/semanal, lista de 30 dias e tarefas paginadas. Limites operacionais: até 62 dias por consulta de eventos e 1.000 eventos por retorno.

## PROMPT 035-A — Hardening — 07/12/2026

Autorização financeira centralizada em `SimulationWorkspaceAccess`: OWNER/ADMIN/MANAGER têm visibilidade financeira completa, ANALYST vê valores comerciais permitidos e VIEWER fica restrito a valores oficiais; endpoints, projeções e exportações foram revisados. Chrome headless encontrou SQL inválido ao vincular documento a contrato porque a consulta de retorno não selecionava `category`, exigida pelo DTO; consulta corrigida e teste `linksDocumentAndReturnsCategoryAndInspectionStatus` adicionado. `mvnw clean verify`: 125 testes Surefire e 1 PackagedJarIT aprovados; smoke autenticado completo passou em infraestrutura descartável. PostgreSQL sintético descartável (17.12, 100 mil linhas PNCP e 10 mil oportunidades): EXPLAIN ANALYZE usou os índices de filtro/quadro e executou em 0,078 ms e 0,071 ms, respectivamente; pgbench com 1/5/10/20 clientes concluiu 9.337/38.665/52.942/84.486 transações em janelas de 2 s, sem falhas; médias 0,214/0,258/0,377/0,472 ms. O parser de percentis do log não foi validado, então p50/p95/p99 não são reportados; isso não mede latência HTTP nem capacidade do sistema completo. Não extrapolar ao serviço ou produção. PNCP respondeu HTTP 200 a uma consulta pública única (página 1, 10 registros); resultado não foi importado. OSV não apontou advisories Maven conhecidos; NPM mantém `tar@7.5.24` HIGH (19 advisories associados) somente na árvore dev. As imagens locais Postgres/RabbitMQ/Mailpit têm advisories críticos/altos e exigem atualização planejada antes de produção. ClamAV não foi ativado devido ao limite Docker observado de 3,5 GiB, insuficiente para folga do scanner junto aos serviços; documentos continuam `NOT_SCANNED`. HTTPS/HSTS/CSP na borda e teste de carga HTTP permanecem pendentes da implantação cloud. Sem migrations novas.

## PROMPT 035-B — Riscos residuais — 07/12/2026

`DocumentInspectionPolicy` agora bloqueia, em `prod`, downloads cujo status não seja `CLEAN`; `NOT_SCANNED` permanece no banco e não é tratado como limpo. Testes unitários e de integração confirmaram bloqueio de `ECONOMIC` para ANALYST/VIEWER em leitura, histórico, versões e download direto; outras categorias continuam dependentes de classificação correta, pois não há inspeção semântica confiável de PDFs arbitrários. Não foi instalado scanner antivírus: a documentação oficial recomenda 3 GiB+ para ClamAV sozinho, incompatível com folga do Docker local de 3,43 GiB compartilhada com os serviços. Inspeção real EICAR/benigna não foi executada; liberação pública de uploads permanece bloqueada até scanner operacional e teste EICAR em ambiente isolado. `./mvnw clean verify` passou (130 testes incluindo PackagedJarIT); Angular passou 69 testes; build de produção: 329,06 kB iniciais, com os cinco avisos CSS existentes. Auditoria npm: uma HIGH em `tar@7.5.24` (`pacote` transitivo sob Angular CLI 21.2.31), 0 na árvore de produção; `npm audit fix --dry-run` não apresentou remediação aplicada e nenhuma versão foi alterada. Uma importação real limitada (modalidade 6, página 1, tamanho 10) foi persistida em PostgreSQL Testcontainer descartável, com checkpoint para página 2; o banco local não recebeu dados PNCP. O benchmark HTTP autenticado não foi executado; resultados pgbench anteriores são somente throughput SQL e não o substituem. OSV Scanner não alcançou `api.osv.dev`, portanto os identificadores CVE nem uma auditoria válida das imagens candidatas não puderam ser confirmados. PostgreSQL 17.12-bookworm passou smoke descartável; Mailpit v1.34.1 informou versão corretamente; RabbitMQ candidato 4.4.x não foi homologado funcionalmente. Nenhum container persistente ou migration foi alterado.
