# ADR 0008 — Credenciais, verificação e recuperação

**Estado:** aceito para a Fase 02, atualizado pela decisão de produto registrada no [ADR 0014](0014-cadastro-e-prevencao-de-pre-sequestro.md).

## Contexto

A primeira versão solicitava apenas o e-mail e definia senha depois da confirmação. O produto passou a solicitar e-mail, senha e confirmação no cadastro tradicional. Essa mudança cria risco de pré-sequestro: alguém pode iniciar um cadastro com o endereço de outra pessoa e uma senha que ela não conhece.

## Decisão

Novas contas são inseridas como `PENDING` com hash Argon2id já calculado. A operação usa unicidade do endereço e `ON CONFLICT DO NOTHING`, sem atualizar qualquer credencial existente. A ativação normal exige o link e confirmação da senha cadastrada. Em registros antigos pendentes sem hash, a senha só é criada depois da prova do e-mail. Para cadastro pendente cuja senha seja desconhecida, uma operação de reivindicação exige token válido recebido na caixa postal, define uma senha escolhida pelo titular, ativa a conta, invalida os outros desafios e registra um evento.

Reenvio recebe apenas o e-mail, retorna `202` uniforme e só emite link para uma conta pendente já existente. A resposta não confirma a existência da conta. O endpoint é limitado e não cria linhas. Senhas nunca são guardadas em texto puro, incluídas no trabalho assíncrono do SMTP ou escritas em log.

## Alternativas consideradas

- Manter senha somente depois da confirmação. Preservava a antiga UX, mas não atendia ao cadastro tradicional escolhido pelo produto.
- Substituir o hash existente em toda solicitação duplicada. Rejeitado porque permitiria troca de credencial por terceiros.
- Não oferecer reivindicação segura. Evitaria substituir credenciais, mas permitiria que um pré-cadastro indevido bloqueasse permanentemente o endereço.
- Permitir reivindicação usando somente e-mail, sem token. Rejeitado porque não demonstraria controle da caixa postal.

## Consequências

V1 e V2 permanecem inalteradas. O esquema já aceita conta pendente sem hash e conta ativa com hash, portanto não há migration nesta decisão. Login segue negado até ativação. O titular de um endereço pré-cadastrado pode recuperar a conta com o token de ativação. A mitigação exige acesso à caixa postal e não impede tentativas limitadas de spam ou contenção temporária do endereço. A entrega atual utiliza a Outbox V5 e RabbitMQ, registrada nos ADRs 0016–0019.

`AuthController`, `AccountService`, `IdentityRepository`, `IdentityNotificationPort`, `NotificationOutboxWriter`, `NotificationConsumer` e as rotas Angular implementam o fluxo. `AuthIntegrationTest`, `auth-page.spec.ts` e a jornada Chrome com Mailpit verificam duplicidade, senha/hash, reenvio, legado sem hash, reivindicação e login.

[OWASP Password Storage](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html) · [OWASP Forgot Password](https://cheatsheetseries.owasp.org/cheatsheets/Forgot_Password_Cheat_Sheet.html)
