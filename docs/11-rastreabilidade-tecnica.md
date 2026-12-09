# Rastreabilidade técnica

| ID | Implementação e arquivos | Teste ou evidência | Limite da fase |
|---|---|---|---|
| RF-01 | `StatusController`, `StatusResponse`, `app.routes.development.ts`, `proxy.conf.json` | `ApiWebTest`, `ProductionWebTest`, `MixedProfilesWebTest`, rotas Angular e requisição via proxy | Diagnóstico técnico local |
| RF-02 | `status.ts`, `status.html` e estilos Material | `status.spec.ts` com transporte HTTP controlado, timeout e cancelamento. `app.routes.spec.ts` verifica a separação dos ambientes | Interface de diagnóstico |
| RF-03 | `ApiExceptionHandler` e configuração de erro Spring | `ApiWebTest` 404 e 405, `ApiUnexpectedErrorTest` 500 | Regras de validação de negócio serão acrescentadas por caso de uso |
| RNF-01 | `backend/.mvn/`, `mvnw*`, `pom.xml`, `package.json`, `package-lock.json` | `clean verify`, Wrapper em cache vazio, `npm ci`, `npm run build` e `npm run test:toolchain` | Atualizações controladas serão necessárias |
| RNF-02 | `.gitignore`, `.env.example`, perfis Spring, Actuator e configuração Angular | Testes com `prod` isolado e em combinações, sanitização e `PackagedJarIT` na porta de gerenciamento | Segurança dos módulos planejada |
| RNF-03 | `docker-compose.yml`, `application.yml`, SQL da V1 | `DatabaseMigrationTest` e consulta ao histórico antes e depois de reiniciar o Compose e iniciar Boot 4.2 no volume existente | Sem tabelas de negócio |
| RNF-04 | Propriedades Maven, Hikari, Hibernate, Jackson, HTTP e HTML | `DatabaseMigrationTest` consulta a zona, encoding e texto da V1. `ApiWebTest` verifica texto de erro em português | Sem timestamps de negócio |
| RNF-05 | Arquivos de teste, guia da IDE, diário e ADRs | Builds, suites Maven e npm, ADRs 0004 e 0005 e comparativo das auditorias | Testes de fluxo futuros conforme os módulos |

RF-04 e RF-06/RF-07 seguem em evolução ou planejados; RF-05 tem catálogo público PNCP implementado com os limites descritos abaixo. Requisitos legais ainda sem validação estão em [fundamentação legal](02-fundamentacao-legal.md).

## Fase 02

| Requisito e regra | Implementação | Teste e evidência | ADR ou limite |
|---|---|---|---|
| RF02-01 · RN02-01/02/03/08/10/11/15/18 | `AuthController`, `AccountService`, `IdentityRepository`, `IdentityNotificationPort`, `NotificationOutboxWriter`, proof cookie e V4/V5 | Cadastro, hash, confirmação com prova, decoy cookie em duplicata, rollback e reenvios concorrentes | [ADR 0008](adr/0008-credenciais-conta-e-email.md) · [ADR 0014](adr/0014-cadastro-e-prevencao-de-pre-sequestro.md) · [ADRs 0016–0019](adr/0016-rabbitmq.md) |
| RF02-02 · RN02-03/04/07 | `SessionService.login/logout`, `IdentitySecurity`, Angular `AuthSession` | Login válido e inválido, desativação, assinatura e expiração, logout e Chrome | [ADR 0007](adr/0007-jwt-rotacao-e-revogacao.md) |
| RF02-03 · RN02-05/06 | `refresh_tokens`, trava da sessão, consumo condicional e revogação | `concurrentRefreshRevokesFamilyAndPersistsTheEvent`, prazo absoluto e reload do Chrome | [ADR 0007](adr/0007-jwt-rotacao-e-revogacao.md). Corrida entre abas sem Web Locks pode exigir login |
| RF02-04 · RN02-09 | `/sessions`, consulta de titularidade e sessão ativa, Angular `SessionsPage` | `listsAndRevokesOnlySessionsOwnedByTheCaller` | [ADR 0010](adr/0010-fronteira-autorizacao.md) |
| RF02-05 · RN02-07/08/12/13/14/15/17/19 | `PasswordRecoveryService`, `RecoveryCrypto`, V3/V5, Outbox cifrada, templates de e-mail e telas OTP | OTP válido/expirado/invalidado, limites por conta/IP/global, concorrência, uso único, reset Argon2id, revogação e elegibilidade antes do SMTP | [ADR 0015](adr/0015-recuperacao-por-otp.md) · [ADR 0017](adr/0017-transactional-outbox.md) |
| RF02-06 · RN02-04/06 | `AuthRateLimiter`, `security_events`, `IdentityRequestContext` | Limitação, respostas equivalentes, reutilização e consulta aos eventos do navegador | [ADR 0009](adr/0009-limitacao-e-eventos.md). Retenção e capacidade alvo pendentes |
| RF02-07 · RN02-09 | UUID do usuário e `sid` no JWT | Contrato autenticado de `/me` | [ADR 0010](adr/0010-fronteira-autorizacao.md). RBAC e multi-tenancy empresariais planejados |
| RNF02-01/02/03 | Filtros, cookie Secure, chaves externas, Argon2, Flyway V2 | CSRF e origem, JAR, hashes persistidos, V1→V2 e concorrência | [ADR 0006](adr/0006-origem-cookies-csrf.md) · [ADR 0007](adr/0007-jwt-rotacao-e-revogacao.md) |
| RNF02-04/05/06 | Formulários Material, CSP, mensagens públicas, eventos e testes regressivos | Chrome, suíte Angular, auditoria npm e matriz de controles | [Modelo de ameaças](12-autenticacao-e-seguranca.md). Sem certificação ASVS ou ensaio em produção |

### Consolidação

| Requisito e regra | Implementação | Evidência | ADR ou limite |
|---|---|---|---|
| RF02-06 · RN02-04 | AuthRateLimiter seleciona cotas específicas antes da compartilhada por ação | Integração com origem bloqueada e cota de refresh disponível após esgotar login | [ADR 0011](adr/0011-concorrencia-e-normalizacao-identity.md) |
| RF02-02/03/04 · RN02-05/06/07/09 | AuthSession, interceptor, X-Session-ID e revogação sem Set-Cookie tardio | Angular com geração obsoleta, logout concorrente em PostgreSQL e duas abas Chrome | [ADR 0011](adr/0011-concorrencia-e-normalizacao-identity.md) |
| RF02-01/05 · RN02-01/08 | Canonicalização de domínio e teto de desafios sob trava do usuário | Parte local preservada no SMTP e primeiro link utilizável após reenvio | [ADR 0011](adr/0011-concorrencia-e-normalizacao-identity.md) |
| RNF02-08/09 · RN02-15/16/17/19 | `notification_outbox` V5, `NotificationOutboxStore`, `NotificationOutboxPublisher`, `NotificationTopology` | Rollback, publisher NACK/indisponibilidade, ack, retry/backoff, duplicidade e DLQ com Testcontainers RabbitMQ | [ADRs 0016–0019](adr/0016-rabbitmq.md). Sem exactly-once SMTP e sem key ring |

| RNF02-01/04 · RN02-02 | Cookie `licitahub_registration` HttpOnly/SameSite/Secure, SHA-256 de proof no V4, ativação normal exige prova do browser e fallback de reivindicação por e-mail | teste sem proof, teste de ativação com proof, senha preservada, revendicação explícita por token e submissão normal UI sem senha | [ADR 0014](adr/0014-cadastro-e-prevencao-de-pre-sequestro.md) |

| RNF02-02/03/04 · RN02-08/12/13/14/15/17/19 | OTP com `SecureRandom`, HMAC externo, buckets PostgreSQL, row locks, autorização digestada, reset e Outbox cifrada na transação | `RecoveryCryptoTest`, `AuthIntegrationTest`, `DatabaseMigrationTest` V1–V5, Angular e Chrome | [ADR 0015](adr/0015-recuperacao-por-otp.md). 4 dígitos com risco residual; relay aceito não prova inbox |

| RF02-01/05 · RN02-03 | Limites em AuthController e AuthPage | Testes Java e Angular verificam 7, 8, 128 e 129 no cadastro, ativação antiga, recuperação e alteração | [ADR 0013](adr/0013-politica-de-comprimento-de-senha.md). MFA planejado |

| RF02-01/05 · RN02-10/11/15/18 | Cadastro idempotente, cookie decoy, `/email-verification-resends`, server cooldown e Outbox transacional | `duplicateRegistrationCannotReplacePendingOrActiveCredentials`, `concurrentVerificationResendsRespectServerCooldownWithoutCreatingDuplicateEvents`, testes Angular de cooldown sem navegação/reload | [ADR 0014](adr/0014-cadastro-e-prevencao-de-pre-sequestro.md). Inbox externa ainda requer confirmação manual |

## Integração PNCP

| Requisito | Implementação | Evidência | Limite |
|---|---|---|---|
| RF-05 · catálogo público e detalhes | `PncpController`, `PncpService`, `PncpApiClient`, V9 e rota lazy `ProcurementPage` | Busca local PostgreSQL, detalhe público e simulação; estado da sincronização em V10 | Detalhes de itens/documentos consultados sob demanda; falha preserva o catálogo local |
| RF-05 · sincronização incremental paginada | `PncpSyncScheduler`, `PncpSyncStore`, `PncpSyncWorker`, `PncpSyncConsumer`, RabbitMQ e V10 | Testcontainers cobre páginas múltiplas, checkpoint/retomada, idempotência, concorrência e fluxo assíncrono | Limite PNCP documentado de 500 por página; probe real em 05/12/2026 recebeu HTTP 503 |
| RF-05 · começar simulação com contratação | `ProcurementSimulationSource`, `SimulationService.createFromProcurement`, FK `source_pncp_procurement_id` | V9 e validação de escopo existente em `SimulationWorkspaceAccess` | Dados de custo/oferta ficam vazios para serem preenchidos; fonte pública não é alterada |

| RF-05 · monitorar contratações | `MonitoringController`, `MonitoringService`, `CompatibilityEngine`, V11 e fila RabbitMQ | Testes determinísticos, PostgreSQL e RabbitMQ Testcontainers; Angular testa falha versus lista vazia e API no escopo | Reavaliação limitada a 200 registros recentes; segmentos/CNAEs indisponíveis no catálogo atual |
| RF-05 · alertas e preferências | `MonitoringDeadlineScheduler`, `MonitoringDigestScheduler`, `NotificationOutboxWriter`, App Shell | Persistência inbox, deduplicação por revisão e prazo, fluxo Outbox existente | SMTP pode duplicar após aceite externo e falha antes da confirmação local |

## Gestão documental — PROMPT 029

| Requisito | Implementação | Evidência / limite |
|---|---|---|
| Documentos privados, upload, versões, checksum, histórico e isolamento | V14, `DocumentService`, `DocumentController`, `DocumentFileStorage`, `LocalDocumentFileStorage`; Angular `/documentos` lazy | `DocumentIntegrationTest`, `LocalDocumentFileStorageTest`, `documents-page.spec.ts`. Arquivos permanecem `NOT_SCANNED` sem antivírus ativo. |
| Checklists vinculados a oportunidades e alertas de vencimento | `opportunity_document_checklists`, `opportunity_document_requirements`, `DocumentExpiryScheduler`, Outbox e inbox | Modelo inicial cobre seis categorias; requisitos dependem do edital. Datas civis usam `LICITAHUB_CALENDAR_ZONE`; dedupe inclui versão e vencimento. |

## Contratos administrativos — PROMPT 031

| Requisito | Implementação | Evidência / limite |
|---|---|---|
| Cadastro manual, por oportunidade elegível ou proposta aceita; ciclo de vida e histórico | V16, `ContractService`, `ContractController`, `ContractsPage` lazy | `ContractIntegrationTest` valida workspace, confirmação da origem, transição e histórico; oportunidade vencida não é tratada como prova de contratação. |
| Execução física por item/unidade e controle financeiro com estornos | Entregas e lançamentos append-only, `BigDecimal`, referências únicas, locks transacionais | Testes cobrem entrega parcial, cálculo financeiro, pagamento parcial, duplicidade e reversão. |
| Aditivos e vigências, obrigações, documentos e alertas | `contract_amendments`, `contract_obligations`, `contract_documents`, `ContractAlertScheduler`, Outbox/inbox | Dedupe de alertas é persistente; e-mail fica desabilitado por padrão; documentos `NOT_SCANNED` são exibidos sem alegação de segurança. |
| Isolamento e interface autenticada | Escopo por workspace validado no backend; Angular em `/contratos` | Chrome headless confirmou entrega parcial e edição, faturamento, pagamento parcial, estorno, aditivo com valor/vigência, obrigação, vínculo documental e persistência após reabertura. Teste também cobriu erro de interação CDP e correção restrita ao helper; não altera o produto. |

## Agenda e tarefas — PROMPT 032

| Requisito | Implementação | Evidência / limite |
|---|---|---|
| Tarefas, subtarefas, histórico, concorrência, recorrência e lembretes | V17, `AgendaService`, `AgendaReminderScheduler`; otimistic versionamento, ocorrências recorrentes gravadas sob demanda, dedupe em PostgreSQL e outbox opcional por preferência | `AgendaIntegrationTest` cobre isolamento pessoal, referência cruzada, recorrência mensal, idempotência de lembrete e edição concorrente. Calendário é limitado a 62 dias; ocorrências não são materializadas indefinidamente. |
| Prazos de PNCP, oportunidades, propostas, documentos, checklists e contratos | Consultas por workspace aos registros originais; datas civis preservadas e instantes convertidos ao fuso configurado | APIs retornam até 1.000 eventos por intervalo. Prazos continuam editáveis somente no módulo de origem; não há sincronização com calendários externos. |
| Interface e acesso | Angular `/agenda` lazy, calendário mensal/semanal, lista de 30 dias, filtros e paginação de tarefas | Testes Angular e Chrome headless; bundle inicial de produção permaneceu abaixo de 500 kB. |
