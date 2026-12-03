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
