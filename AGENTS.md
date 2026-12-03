# Instruções para contribuir com o LicitaHub

- Preserve o escopo da fase aprovada. A Fase 01 contempla a fundação técnica e documental. Aguarde aprovação do desenvolvedor para avançar.
- Organize o monólito por domínios conforme surgirem casos de uso reais. Use DTOs nas fronteiras da API e mantenha decisões de negócio nos módulos responsáveis.
- Use português brasileiro na documentação e inglês nos identificadores técnicos. Use UTF-8. Persista instantes em UTC e preserve o fuso original quando ele tiver significado de negócio.
- Mantenha versões reproduzíveis com o Maven Wrapper, o parent Spring fixado e o lockfile npm. Justifique dependências adicionais e overrides. Execute os testes de ferramental e compare as duas auditorias npm ao alterar a árvore de dependências.
- Crie migrações incrementais via Flyway. Preserve migrações já aplicadas e mantenha o Hibernate em validação de esquema.
- Preserve a separação entre as configurações locais, de teste e de produção. Proteja credenciais e detalhes internos. Use somente fontes oficiais para requisitos legais e contratos PNCP.
- Atualize diário, ADRs e rastreabilidade com decisões, alternativas, fluxos, falhas, testes reais, limitações e perguntas de entrevista.
- Evite mudanças globais, exclusão de arquivos existentes e ações destrutivas sem autorização. Aguarde a revisão do desenvolvedor para o commit inicial e preserve a restrição a `git push`.
