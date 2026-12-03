# Requisitos não funcionais

| ID | Requisito | Critério na Fase 01 |
|---|---|---|
| RNF-01 | Reprodutibilidade | Wrapper com verificação SHA-256, parent Maven fixado, dependências diretas npm exatas e lockfile verificável com `npm ci` |
| RNF-02 | Segurança e privacidade | Segredos externos, erros sem detalhes internos, perfil local isolado e Actuator restrito e diagnóstico desativado sempre que `prod` estiver ativo |
| RNF-03 | Integridade e evolução do esquema | PostgreSQL 17, volume nomeado, Flyway versionado e Hibernate em `validate` |
| RNF-04 | Internacionalização e instantes | UTF-8 no cliente, Java, HTTP, Flyway e banco. UTC no JDBC e na serialização de datas |
| RNF-05 | Manutenibilidade e evidência | Testes automatizados, ADRs, guia da IDE e rastreabilidade com resultados observados |
| RNF-06 | Operação empresarial | SLOs, capacidade, cópias de segurança, restauração e observabilidade a definir antes da operação |

Futuras regras temporais deverão modelar fuso IANA e, quando necessário, data e hora civil na localidade de origem. A fase atual carece de campos temporais de negócio e de evidência de carga ou escalabilidade.

A auditoria da árvore npm inclui as dependências de desenvolvimento. O risco residual e o critério de atualização estão no [ADR de dependências npm](adr/0005-seguranca-dependencias-npm.md).
