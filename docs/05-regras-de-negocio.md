# Regras de negócio

A Fase 01 implementa somente o contrato técnico local com `status: "ok"` quando a rota responde. Esse retorno representa a comunicação HTTP, enquanto `/actuator/health` usa os indicadores de saúde do Spring.

| Tema futuro | Informação a validar |
|---|---|
| Origem e atualização | Contrato oficial de consulta, identificador de publicação e tratamento de alterações |
| Prazos | Semântica oficial de data e hora, localidade, retificações e precedência da fonte |
| Elegibilidade | Edital, disposições legais incidentes e exceções |
| Acesso entre empresas | Fronteira do tenant, papéis, permissões e trilha de auditoria |
| Proteção de dados | Finalidade, acesso, retenção, correção e descarte |

Os itens acima são perguntas de modelagem e pesquisa. Consulte a [fundamentação legal](02-fundamentacao-legal.md).

## Regras da identidade

1. **RN02-01** — Um endereço canônico por conta. A canonicalização usa minúsculas no domínio e preserva a grafia e aliases da parte local.
2. **RN02-02** — O cadastro recebe e-mail, senha e confirmação. Uma conta nova armazena somente o hash Argon2id enquanto permanece pendente. A ativação normal exige link válido e prova de navegador emitida no cadastro, em cookie HttpOnly, sem pedir a senha novamente. O link aberto noutro dispositivo permite ao titular reivindicar a conta definindo a sua senha. Uma conta pendente criada antes da migration V4 não tem prova de navegador e segue o caminho explícito de reivindicação.
3. **RN02-03** — Senhas novas têm 8 a 128 unidades UTF-16. O mesmo limite vale no cadastro, na conclusão de contas antigas, na recuperação e na alteração. A API valida os dois campos de senha do cadastro e sua correspondência. Senhas são armazenadas somente com Argon2id. [ADR 0013](adr/0013-politica-de-comprimento-de-senha.md)
4. **RN02-04** — Apenas conta ativa entra. Senha errada, conta ausente ou desabilitada recebem resposta genérica.
5. **RN02-05** — JWT dura 15 minutos. Família de refresh possui limite absoluto de sete dias.
6. **RN02-06** — Reutilização de token consumido revoga sua família e registra evento.
7. **RN02-07** — Logout revoga a sessão atual. Alteração ou redefinição de senha revoga todas as famílias do usuário.
8. **RN02-08** — Desafios de conta possuem finalidade e são de uso único. Ativação tem prazo de 24 horas. O OTP de recuperação tem quatro dígitos, vence em cinco minutos, admite no máximo três tentativas e só pode ser reenviado após 60 segundos. Novo envio invalida desafio/autorização anterior. A autorização que sucede OTP válido também vence em cinco minutos e só pode ser consumida uma vez.
9. **RN02-09** — Listagem e revogação de sessões são restritas ao titular. Papéis empresariais são validados no vínculo ativo com a empresa.
10. **RN02-10** — Cadastro repetido retorna resposta pública uniforme e nunca substitui hash de conta ativa ou pendente. A unicidade do e-mail e `ON CONFLICT DO NOTHING` preservam a primeira credencial pendente.
11. **RN02-11** — Um link válido pode ser reenviado para conta pendente sem criar conta ou alterar credenciais. Confirmação sem a prova aleatória do navegador nunca ativa a credencial já persistida. O titular da caixa postal pode reivindicar uma conta pendente e escolher outra senha; o token é consumido, as sessões não existem enquanto pendente e os demais desafios são invalidados.
12. **RN02-12** — Limites cumulativos de emissão e validação OTP por identidade, endereço IP e aplicação usam janelas horárias persistidas no PostgreSQL e não são reiniciados por reenvio. Os limites são consumidos antes de verificar se a conta existe e a resposta de solicitação continua uniforme.
13. **RN02-13** — O OTP é vinculado à conta e finalidade `PASSWORD_RESET`; o banco guarda somente HMAC-SHA-256 com chave independente fora do banco. O código nunca é credencial de sessão e não é registrado em logs.
14. **RN02-14** — A redefinição exige autorização aleatória e opaca emitida após OTP válido. Uma transação bloqueia a conta, troca o hash Argon2id, consome a autorização, invalida desafios e tokens de reset anteriores, revoga todas as sessões e registra evento.
15. **RN02-15** — A criação de conta, desafio de confirmação e evento de notificação de cadastro são atômicos no PostgreSQL. Reenvio de confirmação e emissão de OTP persistem desafio e evento na mesma transação.
16. **RN02-16** — A publicação só marca o evento como publicado após publisher confirm positivo e rota confirmada. A ausência do broker deixa o evento no PostgreSQL para retry, sem desfazer cadastro ou solicitação.
17. **RN02-17** — O consumidor só envia quando o desafio referenciado continua válido, não consumido e atual. Duplicatas de mensagem não repetem e-mail após estado terminal persistido; uma falha entre aceite SMTP e confirmação de banco pode causar duplicata.
18. **RN02-18** — Reenvios de confirmação e OTP obedecem cooldown de 60 segundos aplicado no servidor, sob bloqueio transacional do usuário. Respostas permanecem genéricas para identidades ausentes ou existentes.
19. **RN02-19** — E-mails, tokens e códigos de uso único no payload da Outbox são cifrados com AES-GCM e chave independente do HMAC/JWT. O RabbitMQ transporta somente o UUID; credenciais SMTP não entram na mensagem.

[Modelagem e fluxos](12-autenticacao-e-seguranca.md)

## Regras de workspace

1. Cada conta ativa possui um workspace pessoal persistente, sem CNPJ ou CPF. O backend cria o registro de modo idempotente e confere seu titular ao consultar o dashboard pessoal.
2. Cadastro de empresa é opcional. Empresa real exige CNPJ válido; o proprietário e seus dados são criados atomicamente.
3. O workspace de demonstração é um tenant privado por usuário, identificado como `DEMO`, sem CNPJ e sem vínculo com empresa real. Sua criação é controlada por `licitahub.demo.enabled`, habilitada no perfil dev e desabilitada em produção por padrão.
4. Cada operação empresarial revalida sessão, workspace e vínculo no backend. O seletor Angular só escolhe um contexto já retornado pela API e não concede acesso.
5. Cadastro e reenvio de convites são proibidos em workspaces de demonstração. A elegibilidade da Outbox também rejeita esses eventos, protegendo contra envio a destinatários reais.
