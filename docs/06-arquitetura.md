# Arquitetura

O repositório reúne o cliente Angular, a API, infraestrutura e documentação. O backend é um único processo Spring Boot 4.2 organizado em módulos de identidade, negócios/workspaces, PNCP, monitoramento, simulação, oportunidades, documentos, propostas, contratos, agenda, analytics/relatórios e notificações. As regras ficam no módulo responsável; não há microsserviços.

```mermaid
flowchart LR
    A[Navegador Angular] --> B[Servidor Angular e proxy local]
    B --> C[Spring MVC em perfil dev]
    C --> D[DTOs e módulos de domínio]
    C --> E[Advice de erros]
    S[Inicialização do Spring Boot] --> F[Flyway e Hibernate]
    F --> G[PostgreSQL 17]
    C --> H[RabbitMQ e Transactional Outbox]
    H --> I[Consumidor de notificações]
    L[Operação local] --> K[Actuator restrito]
    K --> G
```

O proxy encaminha `/api` no desenvolvimento. A configuração produtiva do cliente exclui a rota de diagnóstico e o controlador Spring é registrado em `dev` ou `test` somente quando `prod` está ausente. Com `prod` ativo, os documentos de configuração local e de testes também ficam inativos. O Actuator usa um conector separado e restrito ao loopback, com `health` sem detalhes e sondas de liveness e readiness desativadas nesta fase. A API usa DTO imutável e respostas de erro no formato Problem Details. A exceção inesperada fica nos logs do servidor.

O Flyway aplica migrações incrementais antes do Hibernate, que valida o esquema; Open Session in View e log SQL ficam desativados. O projeto tem migrações até V17. A configuração Compose/Terraform de produção é preparação e não foi provisionada; domínio, HTTPS real, backups externos, runtime ARM64 e operação pública ainda exigem homologação.

[ADR de modularidade](adr/0001-monolito-modular.md) · [ADR do monorepo](adr/0002-monorepo.md) · [ADR do banco](adr/0003-postgresql-flyway.md)

[ADR de migração Spring Boot](adr/0004-spring-boot-4-2.md) · [ADR de dependências npm](adr/0005-seguranca-dependencias-npm.md)

## Identidade

O domínio `identity` funciona no mesmo processo Spring. No desenvolvimento, o navegador utiliza o proxy local; a configuração preparada para produção serve a SPA e `/api` pela mesma origem. A persistência de identidade usa JDBC explícito nas transações que bloqueiam usuários e sessões, em paralelo à configuração JPA, com o Flyway como responsável pelo esquema.

A identidade individual é a fronteira de autenticação. Empresas e vínculos são implementados no módulo `business`, com autorização revalidada a cada requisição; papéis não são confiados a claims do JWT. [Arquitetura e contratos de identidade](12-autenticacao-e-seguranca.md)

A Fase 02 consolidada usa Transactional Outbox no PostgreSQL, RabbitMQ e um consumidor SMTP dentro do mesmo processo Spring. Não há microserviço: produtor, publicador e consumidor são componentes do módulo `notifications`. [ADRs de RabbitMQ, Outbox, processamento e falhas](adr/0016-rabbitmq.md) · [ADR de Outbox](adr/0017-transactional-outbox.md) · [ADR de processamento](adr/0018-notificacoes-assincronas.md) · [ADR de retentativas/DLQ](adr/0019-retries-dlq.md)

O cadastro envia `email`, `password` e `passwordConfirmation`; `AccountService.register` agora persiste a conta, o token de confirmação digestado e o evento criptografado na mesma transação. `AuthController` retorna a prova em cookie HttpOnly (Secure em produção, SameSite=Lax); duplicatas recebem prova aleatória sem vínculo, preservam a resposta pública e não sobrescrevem hash. A ativação normal exige link de e-mail e cookie do navegador original, sem pedir senha novamente. Se o titular abre o link em dispositivo sem a prova, a reivindicação explícita usa o token e uma senha escolhida pelo titular. V1–V4 permanecem inalteradas; V5 adiciona exclusivamente a Outbox.

A recuperação de senha usa `PasswordRecoveryService` e `RecoveryCrypto`: OTP numérico HMAC protegido com chave externa, limites persistentes por conta/IP/global, bloqueios transacionais por usuário/desafio e autorização opaca única após validação. O reset troca Argon2id, invalida tokens, revoga sessões e grava a notificação de alteração na mesma transação. `NotificationOutboxWriter` usa AES-256-GCM para o payload local na Outbox; RabbitMQ contém somente UUID, as filas são duráveis e as mensagens persistentes. Publisher confirms e manual acknowledgements coordenam publicação/consumo; o consumidor verifica elegibilidade imediatamente antes do SMTP. Entrega é pelo menos uma vez, portanto pode haver duplicidade no intervalo entre aceite do relay e confirmação persistida. O Angular mantém OTP/autorização somente em Signals em memória.

O reenvio de confirmação e de OTP é limitado no servidor por transação e bloqueio da conta; a UI mantém contagem regressiva compartilhada por abas via um timestamp sem PII em `localStorage`. A cota do servidor continua autoritativa. A resposta HTTP continua uniforme e usa `Retry-After: 60`, sem revelar se existe conta.

No Angular, as rotas de identidade são públicas e a `workspaceRoutes` reutilizada pelos perfis dev e prod protege o App Shell com guards de sessão. `AppShell` reúne navegação responsiva, seletor de workspace, perfil e logout. O dashboard pessoal não exibe indicadores fictícios; áreas ainda indisponíveis são identificadas como futuras. Rotas de gestão empresarial exigem contexto empresarial/demonstração ativo e a autorização continua no backend.

## Empresas e tenant

Workspaces compartilham PostgreSQL com isolamento por identificador. A V7 cria `personal_workspaces` e diferencia registros empresariais de demonstração; só a empresa real exige CNPJ. `/api/v1/workspaces` retorna os contextos autorizados e a configuração de disponibilidade da demonstração. O dashboard pessoal verifica que o identificador pertence à conta. Workspaces empresariais continuam sob `/api/v1/businesses/{id}`: `TenantContextResolver` valida sessão não revogada, usuário, vínculo ativo e tipo permitido em cada chamada, e os repositórios recebem o tenant explicitamente. A V6 criou empresas, classificações, vínculos, convites, auditoria e buckets de limite; CNPJ valida dígito verificador numérico ou alfanumérico segundo a especificação da Receita Federal. Convites usam token aleatório digestado, Outbox criptografada e aceitação autenticada pelo e-mail destinatário.

O cadastro empresarial cria empresa, vínculo OWNER, classificações e auditoria na mesma transação. O workspace demo é criado sob flag explícita, sem CNPJ, um por usuário, e usa o mesmo isolamento/RBAC empresarial; criação e reenvio de convites são bloqueados tanto no serviço como na elegibilidade da Outbox. Operações administrativas revalidam e bloqueiam o vínculo do ator; transferência de propriedade é serializada e a constraint parcial mantém no máximo um proprietário ativo. O contexto ativo persiste por aba como um identificador não secreto em `sessionStorage` e é restaurado somente se ainda constar na resposta autorizada do backend; não concede autorização. Ao trocar de conta, o identificador é removido. O workspace pessoal persiste uma linha por conta e permite adicionar uma empresa depois sem substituir ou excluir a conta.

### Simulador de licitações

A rota Angular `/simulador` carrega o editor sob demanda. A API em `/api/v1/workspaces/{workspace}/simulations` consulta a sessão, o proprietário do espaço pessoal ou o vínculo empresarial ativo em cada operação. VIEWER consulta. OWNER, ADMIN, MANAGER e ANALYST podem gravar. O modo empresarial requer uma empresa real autorizada.

A V8 mantém o histórico em `bid_simulations`, com chave estrangeira para exatamente um workspace e versão para detectar edições concorrentes. Cada registro guarda itens por lote, condições e propostas fictícias em um documento JSONB validado. Não alimenta contratos ou indicadores reais. O cálculo usa BRL e BigDecimal. Arredonda cada linha e o tributo sobre a receita ao centavo com HALF_UP. O equilíbrio total conservador divide custos e despesas por (1 − alíquota), com arredondamento para cima. Margem sem receita fica indefinida. A redução altera apenas a receita ofertada e o tributo correspondente. A classificação compara preços totais, com a mesma posição para empates.

### Catálogo público PNCP

A rota lazy `/licitacoes` pesquisa primeiro `pncp_public_procurements` (V9); requisições de busca não esperam a API externa. Um scheduler diário, configurável em `PNCP_SYNC_CRON` (04:00 America/Sao_Paulo por padrão), enfileira as modalidades PNCP documentadas. RabbitMQ processa uma página por mensagem, com fila durável, publisher confirm, ACK manual, lease global e intervalo mínimo de 2 segundos entre chamadas externas. O endpoint `/v1/contratacoes/proposta` aceita `tamanhoPagina` até 500 segundo a [seção 6.4 do Manual PNCP API Consultas v1.0](https://www.gov.br/pncp/pt-br/pncp/manuais/ManualPNCPAPIConsultasVerso1.0.pdf/@@display-file/file); a resposta valida `numeroPagina`, `totalPaginas` e `data`. Cada execução persiste total de páginas e checkpoint em V10 e faz upsert por `numeroControlePNCP` (único em V9). A retomada continua da página confirmada após falha; retentativas são limitadas e usam espera progressiva. Atualização manual fica restrita à allowlist `platform_admin_users`, com cooldown de 15 minutos. O catálogo permanece público e global; simulações e outros dados continuam isolados por workspace. O cliente usa timeout de conexão de 5 s, leitura de 45 s e uma retentativa curta de falhas transitórias. Detalhes consultam itens/documentos sob demanda e preservam a última cópia local quando a origem está indisponível. Em 05/12/2026, a sondagem pública limitada retornou HTTP 503; não houve importação real nessa tentativa.

O catálogo e documentos públicos são globais e independentes de workspace. A criação de simulação verifica o workspace no backend, copia uma referência para a contratação pública via FK da V9 e mantém custos/ofertas privados na linha de `bid_simulations` do usuário/empresa. Quantidades PNCP suportam quatro casas; custos e valores financeiros editáveis continuam respeitando as regras do simulador. A integração é somente leitura; propostas nunca são enviadas ao PNCP.

### Documentos e habilitação

A V14 guarda metadados, versões, histórico, checklists e deduplicação dos alertas; os arquivos ficam fora do webroot em armazenamento local privado, limitado a 10 MiB, com UUID aleatório, assinatura de conteúdo e SHA-256. `DocumentFileStorage` separa persistência de arquivo do serviço JDBC. Todas as operações resolvem o workspace e verificam o escopo no backend. `NOT_SCANNED` é preservado e exibido: este ambiente não possui antivírus ativo. O alerta interno usa dias civis em `LICITAHUB_CALENDAR_ZONE`; as notificações são idempotentes por documento, versão, vencimento, antecedência e destinatário. A API não declara autenticidade ou habilitação jurídica.

### Monitoramento

A rota lazy `/monitoramento` usa `/api/v1/workspaces/{id}/monitoring`. V11 persiste perfis, correspondências, notificações e jobs; o backend revalida o workspace em toda operação. Alterações no catálogo criam jobs idempotentes por contratação e revisão, publicados com RabbitMQ confirms e consumidos com ACK manual. Reavaliação de perfil é limitada aos 200 registros PNCP abertos mais recentes. `CompatibilityEngine` normaliza acentos/caixa, produz score determinístico e justificativas; segmento/CNAE aparecem como dado indisponível enquanto o catálogo não fornecer comparação confiável. Notificações internas são persistentes; e-mails imediatos e resumos usam a Outbox criptografada existente. Entrega SMTP não equivale a entrega final.
