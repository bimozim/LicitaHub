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

RF-04 a RF-07 e RNF-06 são planejados. Os requisitos legais ainda sem validação estão em [fundamentação legal](02-fundamentacao-legal.md). As justificativas, alternativas, falhas, limitações e perguntas estão no [diário técnico](10-diario-tecnico.md).
