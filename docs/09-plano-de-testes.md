# Plano de testes

## Estado de referência

O clone limpo do baseline executou 137 testes Java e `PackagedJarIT`; o teste de migração confirmou V1–V17. Na revisão R-10/R-11/R-12, passaram 74 testes Angular, o teste da toolchain npm, o build de produção, os 31 cenários operacionais simulados, `bash -n` e ShellCheck 0.12.0 nos 11 scripts shell versionados. O bundle inicial foi 343,09 kB e o build reportou 7 avisos CSS por componente. Esses resultados têm datas/ambientes diferentes; confira o diário técnico antes de tratá-los como uma única execução.

| Camada | Comando | Asserções |
|---|---|---|
| Spring MVC | `cd backend && ./mvnw -Dtest=ApiWebTest,ProductionWebTest,MixedProfilesWebTest,ApiUnexpectedErrorTest test` | Contrato 200, erros 404, 405 e 500 sanitizado, cabeçalho `Allow`, diagnóstico ausente em `prod` isolado e combinado com `dev` ou `test` |
| PostgreSQL descartável | `cd backend && ./mvnw clean verify` | PostgreSQL 17 real, aplicação e validação da V1, UTC, UTF-8, Hibernate em `validate` e provedor Bean Validation |
| JAR empacotado | `cd backend && ./mvnw clean verify` | Failsafe inicia o JAR com os três profiles e banco descartável. Exercita duas portas reais, health restrito, descoberta desativada, sondas ausentes, diagnóstico ausente e Problem Details com texto em português |
| Angular | `cd frontend && npm ci && npm test -- --watch=false` | Carregamento, sucesso, falha, nova tentativa, payload inesperado, timeout de cinco segundos, cancelamento por destruição, rota lazy em desenvolvimento e exclusão em produção |
| Ferramental npm | `cd frontend && npm run test:toolchain` | Normalização e glob, arquivos ignorados, cache, extração de pacote local, padrões de delegação TUF e instalação de cabeçalhos locais. O teste de cabeçalhos é pulado no Windows, onde node-gyp requer download adicional de `node.lib` |
| Builds Angular | `npm run build` e `npm run build -- --configuration development` em `frontend/` | Bundle de produção e chunk de diagnóstico exclusivo do build de desenvolvimento |
| Infraestrutura | `docker compose config --quiet`, `docker compose up -d --wait`, `docker compose ps` | Configuração válida, PostgreSQL 17, health check TCP e histórico Flyway persistente após reinício |
| Comunicação | `curl -fsS http://localhost:4200/api/v1/status` e acesso a `http://localhost:4200/status` | Resposta atravessa o proxy. A tela confirma sucesso ou mostra mensagem genérica quando o Spring está indisponível |
| Auditoria npm | `npm audit` e `npm audit --omit=dev` em `frontend/` | Comparar árvore completa e árvore de produção. O aviso alto residual causa saída 1 na auditoria completa |

`mvn test` executa Surefire. `mvn verify` também executa Failsafe após o empacotamento. Os testes com PostgreSQL usam instâncias descartáveis independentes do volume de desenvolvimento e requerem acesso autorizado ao Docker. A verificação do banco já existente usa Compose separadamente. Testes de carga, contratos PNCP e isolamento entre tenants ficam associados às entregas correspondentes. Os resultados reais constam no [diário técnico](10-diario-tecnico.md).

## Fase 02

- `./mvnw clean verify` em `backend/` executa integração de identidade com JUnit, Mockito, MockMvc e PostgreSQL 17. O Failsafe prepara banco em V1, inicia o JAR com ambiente isolado, verifica V2 e testa os cookies Secure.
- `npm test -- --watch=false` em `frontend/` cobre o interceptor, *single-flight*, ausência de reenvio em falha ambígua e separação de URLs próprias e externas. Os testes da fundação permanecem.
- `bash frontend/tools/verify-auth-browser.sh` na raiz usa o JAR empacotado, Node 22, Docker e Chrome. Instalações de Chrome com outro binário podem definir `CHROME_BIN`. O script cria PostgreSQL e Mailpit descartáveis, usa portas locais e percorre a interface pelo proxy. As portas de aplicação podem ser ajustadas por `BROWSER_SMOKE_FRONTEND_PORT`, `BROWSER_SMOKE_BACKEND_PORT` e `BROWSER_SMOKE_HEALTH_PORT`.
- A integração de identidade deve provar cadastro com cookie HttpOnly, rejeição do link sem prova de browser, ativação normal sem reenviar senha, reivindicação com token quando link abre noutro dispositivo, login, OTP/expiração/tentativas/cooldown/limites persistentes, invalidar código anterior, autorização de reset single-use, concorrência, revogação de sessões, falha SMTP e ausência de segredos no log.
- `RecoveryCryptoTest` confirma zeros à esquerda, finalidade e binding do HMAC. `DatabaseMigrationTest` aplica V1–V4 e verifica coluna e constraints de browser proof; containers são descartáveis e não usam o volume local.
- Medição de latência para enumeração, calibração de Argon2 e limites no ambiente-alvo, matriz de navegadores, TLS, proxy confiável e entrega SMTP externa permanecem verificações antes de produção.

[Fluxos, dados e limites](12-autenticacao-e-seguranca.md)

## Consolidação da Fase 02

- A integração PostgreSQL verifica cota antes e depois de uma origem bloqueada, isolamento do orçamento por ação, reenvios sem invalidação, grafia da parte local no SMTP, contexto divergente de cookie e logout concorrente com refresh.
- A suíte Angular controla a fila do Web Lock e a ordem de respostas. Verifica geração alterada antes do envio, refresh tardio, GET tardio, logout em fila e indisponibilidade de coordenação.
- A jornada `bash frontend/tools/verify-auth-browser.sh` usa abas do mesmo Chrome, reidratação simultânea, segundo login com outra identidade e revogação da sessão atual. Confere o único marcador não sensível em localStorage e ausência de dados em sessionStorage.
- A Outbox implementada usa testes de rollback conta/evento, confirm/NACK, broker indisponível em mock, retry/backoff, RabbitMQ Testcontainers, consumo duplicado e encaminhamento de mensagem inválida à DLQ. O limite de duplicidade após aceitação SMTP continua como cenário de falha conhecido.

- A regressão de comprimento testa cadastro, ativação de conta antiga, recuperação e alteração com 7, 8, 128 e 129 unidades UTF-16. O cenário de máximo usa senha multibyte e verifica que trocar o último caractere impede login. O formulário de cadastro recebe e-mail, senha e confirmação. A recuperação continua solicitando somente e-mail.

## Catálogo PNCP

- `PncpApiClientTest` verifica parâmetros e `tamanhoPagina=500`, limite documentado no Manual PNCP API Consultas v1.0, rejeição de 404 fora do contrato e retry limitado após erro 5xx. `PncpSyncWorkerTest` verifica paginação, resposta inválida e entrega duplicada; `PncpCatalogIntegrationTest` verifica checkpoints, retomada, upsert idempotente, allowlist/cooldown e corrida de workers; `PncpSyncRabbitIntegrationTest` percorre duas páginas no Rabbit real via Testcontainers.
- `./mvnw verify`: 75 testes Surefire + 1 `PackagedJarIT`, sem falhas. Angular: 46 testes passaram; build de produção passou com bundle inicial de 317,73 kB (antes 515,65 kB), sem alterar o orçamento de 500 kB. Permanece aviso separado de estilo do componente PNCP (4,55 kB, orçamento 4 kB). A consulta limitada à API real retornou HTTP 503; portanto, a homologação de ingestão real segue pendente, enquanto respostas controladas cobrem a sincronização.

### Cadastro, prova de browser, OTP e reivindicação

- `AuthIntegrationTest` verifica hash Argon2id, confirmação sem senha reenviada, rejeição de link sem cookie, cookie HttpOnly, duplicidade sem substituir credencial ou emitir cookie, reivindicação segura por link, OTP (incluindo expirado, inválido, tentativas, reenvio, limites cumulativos, concorrência, uso único), reset, revogação, falha SMTP e logs sem código/erro do provedor.
- `auth-page.spec.ts` verifica cadastro/login, confirmação de e-mail sem senha, fallback de conta pré-cadastrada, OTP, colagem/reenvio e limites de senha.
- `bash frontend/tools/verify-auth-browser.sh` percorre pelo Chrome cadastro, Mailpit, link no navegador original, login, sessões, recuperação OTP e alteração de senha. Usa PostgreSQL/Mailpit descartáveis e não modifica o volume local.

Na validação do Prompt 022, `./mvnw -B -ntp -Dmaven.repo.local=/tmp/licitahub-maven clean verify` concluiu com 50 testes Surefire e um Failsafe; `npm test -- --watch=false` concluiu com 31 testes, `npm run test:toolchain` com um teste, e os builds Angular de desenvolvimento e produção passaram. A jornada Chrome completa passou após ajustar o script para selecionar link e OTP pelo destinatário/assunto do Mailpit. O Spring iniciou com `SPRING_MAIL_TEST_CONNECTION=true`; o teste explícito de SMTP confirmou STARTTLS, validação TLS, autenticação e aceite do relay para uma mensagem neutra. Inbox Gmail e substituição de remetente ainda requerem validação manual. Evidências detalhadas e falhas transitórias do harness constam no [diário](10-diario-tecnico.md).

### Outbox e RabbitMQ

- `NotificationOutboxUnitTest` prova autenticação AES-GCM/AAD, NACK sem estado publicado, conexão indisponível e backoff limitado.
- `AuthIntegrationTest` usa PostgreSQL 17 e RabbitMQ Testcontainers: rollback de cadastro não deixa linha de Outbox; cadastro é publicado/consumido; mensagens duplicadas não repetem e-mail; mensagem com UUID inválido segue para DLQ. O JavaMailSender é mockado, sem envio externo.
- `DatabaseMigrationTest` valida migrations V1–V5 e a tabela da Outbox no PostgreSQL descartável; `PackagedJarIT` sobe PostgreSQL e RabbitMQ descartáveis, inicia o JAR em profiles combinados e valida Actuator, migrations e cookies de produção.
- O consumidor persiste a conclusão antes de ACK. A entrega SMTP é pelo menos uma vez; se o relay aceitar e o processo falhar antes do estado `DELIVERED`, uma duplicidade pode ocorrer. Essa janela não pode ser eliminada pelo broker.
- O smoke do navegador deve conferir cooldown, botão desabilitado durante a solicitação, ausência de navegação/reload e envio de um único POST por clique. Nenhum teste automatizado usa Brevo.

### Monitoramento

- `CompatibilityEngineTest` cobre normalização de acentos, critérios eliminatórios, dados ausentes e contribuição proporcional de termos desejáveis.
- `MonitoringIntegrationTest` usa PostgreSQL Testcontainers para perfis/resultados isolados por workspace, notificações e idempotência de jobs, incluindo nomes únicos em duplicações.
- `MonitoringRabbitIntegrationTest` comprova publicação, consumo e persistência assíncrona com PostgreSQL e RabbitMQ Testcontainers.
- Angular testa estado vazio, falha de consulta separada de ausência de correspondências e uso somente das APIs internas do workspace.
