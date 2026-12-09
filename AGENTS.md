# Instruções para contribuir com o LicitaHub

- Priorize código funcional, seguro e testável dentro do escopo autorizado; não avance para outra fase sem aprovação.
- Organize o monólito por domínios conforme surgirem casos de uso reais. Use DTOs nas fronteiras da API e mantenha decisões de negócio nos módulos responsáveis.
- Use português brasileiro na documentação e inglês nos identificadores técnicos. Use UTF-8. Persista instantes em UTC e preserve o fuso original quando ele tiver significado de negócio.
- Mantenha versões reproduzíveis com o Maven Wrapper, o parent Spring fixado e o lockfile npm. Justifique dependências adicionais e overrides. Execute os testes de ferramental e compare as duas auditorias npm ao alterar a árvore de dependências.
- Crie migrações incrementais via Flyway. Preserve migrações já aplicadas e mantenha o Hibernate em validação de esquema.
- Preserve a separação entre as configurações locais, de teste e de produção. Proteja credenciais e detalhes internos. Use somente fontes oficiais para requisitos legais e contratos PNCP.
- Atualize apenas a documentação diretamente afetada. Evite novos documentos e ADRs para decisões rotineiras; suspenda perguntas de entrevista até a etapa final.
- Preserve os documentos existentes e prefira alterações pequenas e objetivas.
- Evite mudanças globais, exclusão de arquivos existentes e ações destrutivas sem autorização. Aguarde a revisão do desenvolvedor para o commit inicial e preserve a restrição a `git push`.
