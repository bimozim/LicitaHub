# ADR 0013 — Comprimento de novas senhas

**Estado:** aceito na Fase 02 por decisão de produto.

## Contexto e decisão

Reduzir o mínimo de 15 para 8 e manter o máximo de 128 caracteres ao definir senha no cadastro, na reivindicação/ativação de contas antigas, recuperação e alteração. A API aplica a regra mesmo quando uma requisição ignora o formulário. Login e senha atual verificam a credencial armazenada, mantendo suporte a hashes existentes. O cadastro tradicional recebe senha e confirmação, e Argon2id é aplicado antes da persistência. A ativação normal verifica a senha já cadastrada sem alterá-la.

`AuthController.java` mantém os limites compartilhados pelos DTOs. `auth-page.ts` os aplica aos formulários e fornece mensagens. Java e Angular medem o comprimento em unidades UTF-16. Um caractere Unicode suplementar ocupa duas unidades. O sistema rejeita excesso de comprimento e valores inteiramente em branco sem truncar ou alterar senhas aceitas. Não há migration, rehash em lote ou alteração dos parâmetros Argon2id. Testes verificam 7, 8, 128 e 129 unidades, usam caracteres multibyte e confirmam que mudar o último caractere de uma senha no limite invalida a autenticação. A API também compara `passwordConfirmation` com `password` no cadastro.

## Impacto e alternativas

Manter 15 caracteres seria mais alinhado à orientação OWASP para login sem MFA. Reduzir para 8 favorece a decisão de produto e permite senhas mais fáceis de adivinhar, sobretudo as comuns ou reutilizadas. Argon2id aumenta o custo de cada tentativa offline e a limitação de tentativas ajuda contra adivinhação online. A verificação de e-mail comprova posse durante o cadastro. O login continua com um único fator.

MFA está planejado, sujeito a aprovação e desenho próprio. A política de senhas deve ser revisitada antes da publicação e junto ao trabalho de MFA. [OWASP Authentication](https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html#implement-proper-password-strength-controls) · [RFC 9106](https://www.rfc-editor.org/rfc/rfc9106.html)
