# Plano de testes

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
