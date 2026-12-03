# ADR 0004 — Migração para Spring Boot 4.2

**Estado:** aceito na consolidação da Fase 01.

## Contexto e problema

O parent 3.5.16 utilizado na fundação foi o último lançamento com manutenção pública da linha 3.5.x. O projeto ainda tem uma API de diagnóstico e nenhuma entidade de negócio. Migrar neste momento reduz o número de contratos e mapeamentos a revisar. O Spring Boot 4.2.0 é estável, recebe manutenção pública e aceita Java 21 e Maven 3.9.12. [Fim do suporte público da linha 3.5](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/) · [Lançamento do 4.2.0](https://spring.io/blog/2026/11/19/spring-boot-4-2-0-available-now/) · [Requisitos do Spring Boot](https://docs.spring.io/spring-boot/system-requirements.html)

## Alternativas

- Manter 3.5.16 para desenvolvimento conservaria o ambiente anterior e manteria a pendência de suporte.
- Adotar suporte comercial na série 3.5 reduziria o trabalho de migração e dependeria de contratação.
- Migrar para 4.0.x ou 4.1.x manteria suporte público, com os mesmos saltos principais de Spring, Hibernate, Testcontainers e JUnit e outro ciclo de atualização de linha no horizonte.
- Adotar 4.2.x reúne manutenção pública e a linha estável mais recente confirmada nesta rodada.

## Decisão e justificativa

Fixar o parent em 4.2.0, manter Java 21 e Maven Wrapper 3.9.12 e aceitar JUnit Jupiter 6 conforme autorizado. O BOM gerencia Spring Data JPA, Hibernate, Bean Validation, Jackson, Flyway, Mockito e Testcontainers. Usar os starters Web MVC, Web MVC Test e Flyway do Boot 4. Testcontainers 2 usa artefatos com prefixo `testcontainers-` e a classe PostgreSQL no pacote do módulo. O contrato HTTP continua sendo o record de diagnóstico e Problem Details para erros MVC. [Guia de migração](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide) · [Notas do Spring Boot 4.2](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.2-Release-Notes) · [Testcontainers 2](https://github.com/testcontainers/testcontainers-java/releases/tag/2.0.0)

## Consequências e verificação

- `spring.servlet.encoding` preserva UTF-8. Jackson 3 usa a configuração de UTC, e os testes verificam o JSON e o texto em português do contrato existente.
- `prod` exclui as configurações locais de `dev` e `test` quando há combinação de profiles. A expressão do controlador também exige ausência de `prod`. As sondas automáticas do Actuator ficam desativadas para preservar somente a saúde básica na porta de gerenciamento.
- O Flyway 12 deve aceitar um banco vazio e o histórico gerado pelo Flyway 11. A V1 aplicada é preservada. Hibernate continua em `validate`, e o teste consulta a propriedade efetiva do JPA.
- O Maven Failsafe executa o JAR reempacotado em outro processo com PostgreSQL descartável, duas portas alocadas pelo sistema e requisições reais de loopback. A inspeção separada do volume existente verifica o caminho de atualização.
- Entidades e serialização de datas de domínio deverão ter seus próprios testes quando forem implementadas. O provisionamento de papéis distintos para migração e aplicação continua planejado para a operação empresarial.
