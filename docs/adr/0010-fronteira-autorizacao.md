# ADR 0010 — Fronteira da identidade e autorização empresarial

**Estado:** aceito para a Fase 02.

O módulo fornece identificador global do usuário e do contexto de sessão. A autorização atual se restringe à titularidade de sessões e à verificação de sessão para ações sensíveis. Os JWTs carregam identificadores mínimos. Consideramos incluir papéis no cadastro, mas papéis empresariais dependem da participação em uma empresa específica e podem mudar durante a validade do token.

A autoridade global `PLATFORM_ADMIN` e os papéis empresariais `COMPANY_ADMIN`, `MANAGER`, `ANALYST` e `VIEWER` ficam planejados. O futuro módulo empresarial resolverá permissões por vínculo, com isolamento por empresa. Nenhuma empresa ou autoridade empresarial é criada nesta fase. A integração testa que um usuário não pode revogar sessões de outro.
