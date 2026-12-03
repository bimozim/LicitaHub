# Arquitetura

O repositório reúne cliente, servidor, infraestrutura e documentação. O back-end é um único processo Spring Boot 4.2 e terá módulos organizados por domínio, com suas regras encapsuladas e colaboração por interfaces explícitas onde houver necessidade. A estrutura atual tem o ponto de entrada, o diagnóstico técnico e o tratamento HTTP compartilhado.

```mermaid
flowchart LR
    A[Navegador Angular] --> B[Servidor Angular e proxy local]
    B --> C[Spring MVC em perfil dev]
    C --> D[DTO de diagnóstico]
    C --> E[Advice de erros]
    J[Inicialização do Spring Boot] --> F[Flyway e Hibernate]
    F --> G[PostgreSQL 17]
    H[Operação local] --> I[Actuator em loopback]
    I --> G
```

O proxy encaminha `/api` no desenvolvimento. A configuração produtiva do cliente exclui a rota de diagnóstico e o controlador Spring é registrado em `dev` ou `test` somente quando `prod` está ausente. Com `prod` ativo, os documentos de configuração local e de testes também ficam inativos. O Actuator usa um conector separado e restrito ao loopback, com `health` sem detalhes e sondas de liveness e readiness desativadas nesta fase. A API usa DTO imutável e respostas de erro no formato Problem Details. A exceção inesperada fica nos logs do servidor.

O Flyway cria o esquema configurado e aplica migrações antes do Hibernate. JPA usa a validação de esquema, desabilita Open Session in View e SQL no log. Configure URLs JDBC de produção com `currentSchema=licitahub` para que consultas futuras sem qualificação usem o esquema esperado. Os detalhes de provisionamento, privilégios e monitoramento de uma implantação produtiva fazem parte do roadmap.

[ADR de modularidade](adr/0001-monolito-modular.md) · [ADR do monorepo](adr/0002-monorepo.md) · [ADR do banco](adr/0003-postgresql-flyway.md)

[ADR de migração Spring Boot](adr/0004-spring-boot-4-2.md) · [ADR de dependências npm](adr/0005-seguranca-dependencias-npm.md)
