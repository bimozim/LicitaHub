# LicitaHub

LicitaHub é um projeto de portfólio para apoiar o acompanhamento e o planejamento de participação em contratações públicas brasileiras. O catálogo usa dados públicos do PNCP quando disponíveis. A aplicação é complementar aos canais oficiais e não envia propostas nem representa o Governo.

## Funcionalidades

- Cadastro, confirmação de e-mail, login, sessões e recuperação de senha por OTP.
- Workspaces pessoais, empresariais e de demonstração, empresas, convites, equipes e RBAC.
- Catálogo público PNCP com sincronização paginada em segundo plano; monitoramento por perfis e correspondência determinística.
- Simulações de licitação identificadas como estimativas internas.
- CRM de oportunidades com Kanban e lista; documentos privados e checklists; propostas comerciais; contratos e execução; agenda e tarefas.
- Dashboard gerencial e relatórios com isolamento por workspace e permissões financeiras.

O estado de implementação e as limitações de cada módulo estão no [roadmap](docs/08-roadmap.md). Integrações com o governo são somente leitura; etapas comerciais e documentos registrados pelo usuário não alteram sistemas oficiais.

## Arquitetura e tecnologias

O produto é um monólito modular: uma API Spring Boot 4.2 com módulos organizados por domínio, um cliente Angular e serviços de suporte. Não há microsserviços.

- Java 21, Spring Boot, Spring Security, JWT e Argon2id.
- Angular 21, TypeScript e Angular Material/CDK.
- PostgreSQL 17 e Flyway; as migrações são incrementais e o Hibernate valida o esquema.
- RabbitMQ/Spring AMQP para trabalho assíncrono. A Transactional Outbox grava a intenção no mesmo commit da operação de negócio; publicação e consumo são idempotentes e podem entregar pelo menos uma vez.
- Docker Compose para desenvolvimento; Docker, Nginx, Terraform e GitHub Actions preparados para uma implantação futura.

Os dados empresariais e pessoais são associados explicitamente a workspaces. O backend revalida vínculo, papel e autorização a cada operação; o frontend não é a barreira de segurança. OWNER, ADMIN, MANAGER, ANALYST e VIEWER possuem permissões distintas, inclusive para informações financeiras.

## Segurança e limitações

Tokens de sessão são mantidos em cookies protegidos; OTP, senhas e tokens de autenticação não são armazenados em Web Storage. Payloads sensíveis da Outbox são cifrados. Arquivos ficam em armazenamento privado, com validação de formato, limite, checksum e autorização por workspace. Em produção, downloads exigem resultado `CLEAN`; documentos `NOT_SCANNED` permanecem bloqueados.

O projeto não está homologado para hospedagem pública. Riscos conhecidos incluem uma vulnerabilidade HIGH transitiva `tar@7.5.24` apenas na árvore de desenvolvimento Angular (R-01), achados CRITICAL/HIGH nas imagens PostgreSQL e ClamAV e no estágio de build Node (R-02), além da pendência R-04 mantida aberta. A auditoria Maven R-03 consultou 178 componentes na OSV sem correspondências conhecidas. Achados de scanner precisam de triagem de aplicabilidade, não equivalem automaticamente a exploração. HTTPS real, runtime ARM64, backups externos/restauração e inspeção ClamAV final ainda dependem de homologação. Consulte [preparação de infraestrutura](deploy/README.md).

## Execução local

Pré-requisitos: Java 21, Node.js 22, npm 10, Docker com Compose e acesso aos repositórios de dependências. O Maven Wrapper fixa a distribuição Maven.

1. Crie o arquivo local de configuração, sem reutilizar credenciais de produção:

   ```bash
   install -m 600 .env.example .env
   ```

2. Preencha os valores locais necessários no `.env`. Para reutilizar um volume PostgreSQL existente, mantenha a senha já configurada nele. Confira a interpolação e inicie apenas os serviços locais:

   ```bash
   docker compose config --quiet
   docker compose --profile mail up -d --wait postgres rabbitmq mailpit
   ```

3. Em um terminal Bash na raiz, exporte as variáveis e inicie o backend:

   ```bash
   set -a; source ./.env; set +a
   cd backend
   ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
   ```

4. Em outro terminal, inicie o Angular:

   ```bash
   cd frontend
   npm ci
   npm start
   ```

   Acesse `http://localhost:4200`. A porta SMTP/Web de Mailpit e o Actuator local estão descritos no [guia de ambiente](docs/07-ambiente-de-desenvolvimento.md). Spring Boot não carrega `.env` automaticamente; as variáveis precisam estar no ambiente do processo.

## Testes

```bash
cd backend && ./mvnw -B -ntp clean verify
cd ../frontend && npm run test:toolchain
npm test -- --watch=false
npm run build -- --configuration production
```

Integrações usam containers descartáveis quando Testcontainers está disponível. Evidência de referência: o clone limpo do baseline concluiu 137 testes Java e `PackagedJarIT`; nesta revisão passaram 74 testes Angular, o teste da toolchain npm e 31 cenários operacionais simulados. O build Angular de produção desta revisão gerou bundle inicial de 343,09 kB e 7 avisos CSS por componente, sem ultrapassar o limite inicial de 500 kB. Esses resultados não equivalem a homologação cloud.

## Documentação

- [Visão do produto](docs/01-visao-do-produto.md) · [Arquitetura](docs/06-arquitetura.md) · [Roadmap e pendências](docs/08-roadmap.md)
- [Ambiente de desenvolvimento](docs/07-ambiente-de-desenvolvimento.md) · [Plano de testes](docs/09-plano-de-testes.md)
- [Segurança e autenticação](docs/12-autenticacao-e-seguranca.md) · [Preparação de infraestrutura](deploy/README.md)
