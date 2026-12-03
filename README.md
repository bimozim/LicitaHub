# LicitaHub

Fundação técnica de uma plataforma SaaS para apoiar empresas no acompanhamento de contratações públicas brasileiras. A Fase 01 entrega infraestrutura PostgreSQL, migração Flyway, configurações por ambiente, testes e diagnóstico Angular–Spring disponível em desenvolvimento.

A integração com o PNCP e os módulos de negócio estão planejados. O LicitaHub é uma ferramenta de apoio complementar aos canais oficiais.

O back-end usa Spring Boot 4.2.0, Java 21 e JUnit 6. O front-end mantém Angular 21, CLI 21.2.31 e Material 21.

## Desenvolvimento local

Pré-requisitos. Java 21, Node.js 22 compatível, npm, Docker com Compose e acesso aos registros de dependências. O Maven Wrapper instala a distribuição Maven fixada.

1. Se ainda não houver um `.env` na raiz, crie-o com `install -m 600 .env.example .env`. Preencha `POSTGRES_PASSWORD` com a credencial de desenvolvimento. Se for reutilizar um volume, use a senha vigente no PostgreSQL. Se 5432 estiver ocupada, configure `POSTGRES_PORT=55432`.
2. Na raiz, rode `docker compose config --quiet` e `docker compose up -d --wait`.
3. Em um terminal Bash na raiz, carregue o arquivo local com `set -a; source ./.env; set +a`. No mesmo terminal, execute `cd backend` e `./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`.
4. Em outro terminal, execute `cd frontend`, `npm ci` e `npm start`. Abra `http://localhost:4200/status`.

O Spring Boot lê as variáveis do processo após o carregamento pelo shell. Ele não lê o arquivo `.env` automaticamente. O Actuator responde em `http://127.0.0.1:8081/actuator/health`. Para reproduzir testes, verificar a migração ou configurar a IDE, consulte o [guia de ambiente](docs/07-ambiente-de-desenvolvimento.md) e o [plano de testes](docs/09-plano-de-testes.md).

## Estrutura

- `backend/` mantém a API, os perfis Spring, as migrações e os testes Java.
- `frontend/` mantém o cliente Angular, o lockfile, o proxy local e os testes de componentes.
- `docs/` mantém a visão, os requisitos, o roteiro, o diário e a matriz de rastreabilidade.
- `docs/adr/` registra as decisões de arquitetura.
- `docker-compose.yml` define a infraestrutura local de banco de dados.

[Arquitetura](docs/06-arquitetura.md) · [Roadmap](docs/08-roadmap.md) · [Diário técnico](docs/10-diario-tecnico.md) · [Rastreabilidade](docs/11-rastreabilidade-tecnica.md)
