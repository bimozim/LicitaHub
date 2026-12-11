# LicitaHub

### Plataforma Full Stack de Gestão de Licitações Públicas

**Java 21 · Spring Boot · Angular 22 · PostgreSQL · RabbitMQ · Docker**

O LicitaHub é uma aplicação full stack para centralizar a consulta, o monitoramento, o planejamento e a gestão interna de oportunidades de contratação pública. O projeto aplica engenharia de software a um domínio com múltiplos atores, dados de origem pública, informações privadas por workspace e fluxos operacionais relacionados.

Desenvolvido como projeto de portfólio, demonstra competências em desenvolvimento Java Backend, integração Full Stack, arquitetura modular, segurança de aplicações, persistência relacional, mensageria, testes automatizados e automação de infraestrutura.

## Funcionalidades por domínio

### Identidade e workspaces

- Cadastro, confirmação de e-mail, autenticação, sessões e recuperação de senha por OTP.
- Workspaces pessoais, empresariais e de demonstração, com empresas, equipes, convites e papéis.
- Autorização revalidada no backend e separação de dados pelo workspace ativo.

### Inteligência de contratações

- Catálogo persistido de contratações públicas do PNCP, com sincronização paginada assíncrona quando o serviço externo está disponível.
- Perfis de monitoramento com critérios configuráveis, compatibilidade determinística e justificativas.
- Simulações de licitação com dados e resultados identificados como estimativas internas.

### Gestão comercial e operacional

- Oportunidades com quadro Kanban, lista, filtros, histórico e acompanhamento por workspace.
- Propostas comerciais com composição de preços, versões, revisão e exportação PDF.
- Contratos com acompanhamento de ciclo de vida, entregas, registros financeiros, aditivos e obrigações.
- Agenda, tarefas, recorrência, prazos e compromissos derivados dos módulos de origem.

### Documentos e análise

- Documentos privados com metadados, versões, vencimentos e checklists de habilitação.
- Dashboard gerencial e relatórios com filtros, exportação e respeito às permissões financeiras.

## Arquitetura

O backend é um monólito modular executado em um processo Spring Boot, com módulos organizados por domínio. Angular fornece a interface web. PostgreSQL armazena dados relacionais e a Transactional Outbox; RabbitMQ encaminha trabalho assíncrono.

```mermaid
flowchart LR
    User[Usuário] --> SPA[Angular 22]
    SPA -->|REST /api| API

    subgraph App[Monólito modular — Spring Boot]
        API[API e segurança]
        Domains[Módulos de domínio]
        OutboxWriter[Adaptador de notificações]
        Publisher[Publicador da Outbox]
        Consumer[Consumidor de notificações]
        API --> Domains
        Domains --> OutboxWriter
    end

    OutboxWriter --> DB[(PostgreSQL 17<br/>dados e Outbox)]
    Publisher --> DB
    Publisher -->|publicação confirmada| MQ[RabbitMQ]
    MQ -->|mensagem persistente| Consumer
    Consumer --> DB
    Consumer --> SMTP[SMTP<br/>Mailpit local ou provedor configurado]
    Domains -->|consulta pública, somente leitura| PNCP[API do PNCP]
    Domains --> Files[(Armazenamento privado)]
    Files --> Scanner[ClamAV, quando habilitado]
    Nginx[Nginx<br/>configuração preparada] -.-> SPA
    Nginx -. encaminha /api .-> API
```

No desenvolvimento, o servidor Angular encaminha `/api` à API local. Nginx está preparado para servir a SPA e encaminhar a API em uma implantação futura.

## Competências e decisões de engenharia

- **Backend Java:** APIs REST com DTOs e validação; regras de negócio separadas por domínio; integração com PostgreSQL via JPA e JDBC.
- **Monólito modular:** fronteiras de domínio explícitas sem introduzir microsserviços para fluxos que podem ser atendidos no mesmo processo.
- **Inversão de dependência entre módulos:** contratos de notificação são definidos por interfaces de porta; o adaptador central grava os eventos na Outbox.
- **Transactional Outbox:** a intenção de notificação é inserida na mesma transação dos dados de negócio. O publicador marca o evento como publicado somente após confirmação e roteamento pelo broker.
- **Concorrência e idempotência:** leases, locks e estados persistidos controlam a reivindicação e o processamento de eventos; ACK manual evita confirmar mensagens antes do resultado do consumidor.
- **Entrega de mensagens:** o processamento é pelo menos uma vez, não exactly-once. Uma falha entre a aceitação SMTP e a persistência do estado final ainda pode causar uma entrega duplicada.
- **Segurança multi-tenant:** vínculo, papel e permissões financeiras são verificados no backend; identificadores enviados pelo frontend não concedem acesso.
- **Integridade dos dados:** migrations incrementais, constraints e índices no PostgreSQL; Hibernate valida o esquema. Cálculos financeiros autoritativos usam `BigDecimal`.
- **Controle concorrente:** versões e verificações de estado protegem alterações simultâneas nos fluxos que requerem controle otimista.

## Stack tecnológica

| Camada | Tecnologias |
|---|---|
| Interface web | Angular 22, TypeScript, Angular Material e Angular CDK |
| Backend | Java 21, Spring Boot 4.2, Spring MVC, Spring Security, Spring Data JPA e JDBC |
| Identidade | JWT, cookies HttpOnly para renovação de sessão, Argon2id e OTP |
| Persistência | PostgreSQL 17, Flyway e Hibernate em modo de validação |
| Mensageria | RabbitMQ e Spring AMQP |
| Documentos | Armazenamento privado local e política de inspeção de arquivos |
| Testes | JUnit, Spring Test, Maven Failsafe, Testcontainers e testes Angular |
| Infraestrutura | Docker Compose, Dockerfiles, Nginx, Terraform para OCI e Azure, GitHub Actions |

## Segurança e dados

Senhas são protegidas com Argon2id. O access token é mantido em memória no navegador; o refresh token usa cookie HttpOnly. Tokens e senhas não são armazenados em `localStorage` ou `sessionStorage`. Requisições mutáveis aplicam proteção CSRF, e respostas públicas de autenticação não revelam se uma conta existe.

Dados pessoais, empresariais, demonstrativos e simulados mantêm contextos distintos. Permissões de leitura e escrita, inclusive as financeiras, são aplicadas pela API e às exportações.

Documentos ficam fora da área pública do frontend, com validação de formato e tamanho, checksum e autorização por workspace. A política de produção bloqueia downloads sem resultado de inspeção `CLEAN`; `NOT_SCANNED` não significa arquivo seguro. A homologação operacional do scanner está descrita na [documentação de infraestrutura](deploy/README.md).

## Modelagem e persistência

O PostgreSQL usa o schema `licitahub`, identificadores UUID, chaves estrangeiras, constraints e índices definidos pelas migrations. O Flyway aplica alterações incrementais até V17; Hibernate opera com `ddl-auto=validate` e não altera o esquema. Instantes são persistidos em UTC, preservando a semântica de datas civis de negócio.

## Mensageria assíncrona

Eventos de notificação são gravados na Outbox dentro da transação de origem. O publicador envia ao RabbitMQ mensagens persistentes com referências aos eventos, aguarda publisher confirm e verifica o roteamento. O consumidor usa ACK manual e estados persistidos para distinguir eventos processados, ocupados, expirados ou terminais. Falhas têm retentativas limitadas, backoff e DLQ. O efeito externo de e-mail permanece sujeito à semântica pelo menos uma vez descrita acima.

## Testes automatizados

O backend possui testes unitários e de integração. Testcontainers fornece PostgreSQL e RabbitMQ descartáveis para os testes que exigem esses serviços, e Maven Failsafe verifica o JAR empacotado. Os testes cobrem fluxos de domínio, autenticação, isolamento, permissões, concorrência e mensageria. O frontend tem testes automatizados e teste da toolchain; scripts operacionais possuem cenários simulados não destrutivos.

Comandos a partir da raiz do repositório:

```bash
cd backend
./mvnw -B -ntp clean verify

cd ../frontend
npm ci
npm run test:toolchain
npm test -- --watch=false
npm run build -- --configuration production
```

Os testes de integração que usam Testcontainers requerem Docker. Uma suíte local aprovada não substitui a homologação do ambiente de implantação.

## Infraestrutura e automação

Docker Compose define os serviços locais. O repositório também contém Dockerfiles, configuração Nginx, Compose de produção, Terraform para OCI e Azure e workflows GitHub Actions separados para CI, auditoria de segurança e release. O CI valida builds, testes e configuração automaticamente. A auditoria independente de dependências, imagens, configuração e segredos é executada sob demanda pelo workflow manual e antes de releases; o release de produção reutiliza os mesmos scanners e critérios como gate obrigatório. A infraestrutura Azure está sendo preparada para homologação privada. Esses arquivos demonstram preparação de infraestrutura e automação, não uma implantação pública existente.

## Estrutura do repositório

```text
backend/                 API Spring Boot, migrations e testes Java
frontend/                Aplicação Angular, testes e configuração Nginx
deploy/                  Imagens, scripts e instruções operacionais
terraform/oci/           Infraestrutura como código de referência para Oracle Cloud
terraform/azure/         Infraestrutura como código para homologação privada Azure
docs/                    Visão do produto, arquitetura, segurança e validação
.github/workflows/       Workflows de CI, auditoria, ciclo de vida Azure e release manual
docker-compose.yml       Serviços locais de desenvolvimento
compose.production.yml   Configuração preparada para produção
```

## Execução local

Pré-requisitos: Java 21, Node.js 22, npm 10, Docker com Docker Compose e acesso aos repositórios de dependências.

1. Crie a configuração local privada e preencha os valores necessários com credenciais exclusivas de desenvolvimento:

   ```bash
   install -m 600 .env.example .env
   ```

   Gere as chaves locais e confira as variáveis conforme o [guia de desenvolvimento](docs/07-ambiente-de-desenvolvimento.md). O exemplo usa Mailpit como destino local de e-mail. Não reutilize credenciais de produção.

2. Valide a configuração e inicie os serviços locais:

   ```bash
   docker compose config --quiet
   docker compose --profile mail up -d --wait postgres rabbitmq mailpit
   ```

3. Em um terminal Bash na raiz, exporte as variáveis para o backend:

   ```bash
   set -a
   source ./.env
   set +a
   cd backend
   ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
   ```

4. Em outro terminal, instale as dependências e inicie o frontend:

   ```bash
   cd frontend
   npm ci
   npm start
   ```

   A interface fica em `http://localhost:4200` e a caixa de testes do Mailpit em `http://localhost:8025`. O Actuator local usa a porta 8081 e fica restrito ao loopback. Spring Boot não carrega `.env` automaticamente; as variáveis precisam estar no ambiente do processo.

Use dados sintéticos no desenvolvimento. PostgreSQL e RabbitMQ locais usam volumes persistentes; não remova volumes para reiniciar os serviços. Consulte o [guia de desenvolvimento](docs/07-ambiente-de-desenvolvimento.md) para detalhes de configuração.

## Contexto do projeto

O LicitaHub é um projeto de portfólio, não uma plataforma oficial do Governo nem um produto comercial em operação. A integração PNCP consulta dados públicos; não transmite propostas, emite certidões ou altera registros governamentais. A aplicação ainda não está implantada nem homologada para operação pública. Limitações técnicas e requisitos de infraestrutura permanecem nos documentos específicos do repositório.

## Autoria

**Miguel Monteiro da Silva** · [GitHub: bimozim](https://github.com/bimozim)
