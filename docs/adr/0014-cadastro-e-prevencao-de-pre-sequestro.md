# ADR 0014 — Cadastro tradicional e prevenção de pré-sequestro

**Estado:** aceito para a evolução da Fase 02 por decisão de produto.

## Contexto e problema

O cadastro anterior criava a conta a partir do e-mail e definia a senha ao confirmar o link. A decisão de produto agora pede e-mail, senha e confirmação durante o cadastro. Persistir essa senha antes da verificação exige impedir que duplicatas substituam credenciais e que uma pessoa ative uma senha desconhecida definida por quem iniciou uma solicitação indevida.

## Alternativas

1. Guardar a senha enviada no texto puro até o e-mail ser confirmado. Rejeitada por expor a credencial em banco, fila e logs.
2. Atualizar o hash a cada novo cadastro com mesmo endereço. Rejeitada porque permite sobrescrever a credencial de uma conta pendente ou ativa.
3. Criar a conta somente depois do link e voltar a solicitar a senha. Rejeitada como fluxo principal por não preservar o cadastro tradicional.
4. Gravar hash no primeiro cadastro, preservar o hash com `ON CONFLICT DO NOTHING`, exigir prova aleatória vinculada ao navegador de cadastro para ativação normal e oferecer reivindicação por token para o titular da caixa. Escolhida após auditoria de segurança.

## Decisão e funcionamento

`POST /api/v1/auth/registration` valida e-mail, senha entre 8 e 128 unidades UTF-16 e confirmação, aplica Argon2id, gera prova de navegador aleatória de 256 bits e insere usuário `PENDING` com SHA-256 dessa prova. V4 adiciona apenas a coluna nullable `users.registration_proof_hash`; usuários existentes não são alterados. A chave única do e-mail arbitra corridas. Conflitos não modificam a linha, não retornam cookie e não disparam um novo e-mail de registro; a resposta continua `202` para reduzir enumeração. O segredo bruto retorna apenas em cookie HttpOnly, SameSite=Lax, Secure em produção e dura 24 horas. O token opaco de e-mail também dura 24 horas e somente seu digest é persistido.

`POST /email-verifications` recebe apenas o token no corpo e a prova pelo cookie. A transação bloqueia o usuário, confirma desafio e estado pendente e compara o SHA-256 da prova em tempo constante com a coluna V4. Essa confirmação comum preserva o hash e não pede senha novamente. Sem prova no browser original, o endpoint não ativa a credencial. O titular que abre o link em outro dispositivo ou reconhece pré-cadastro indevido usa `/email-verifications/claim` e escolhe a senha após a prova de e-mail; esse caminho substitui o hash pendente, ativa, consome o token, invalida os demais e registra evento. Isso também conclui contas antigas sem hash.

`POST /email-verification-resends` aceita apenas e-mail, não cria conta e não altera credenciais. `POST /email-verifications/claim` recebe token e uma senha nova escolhida pelo titular da caixa postal. A operação só funciona para conta pendente com desafio de ativação válido, grava Argon2id, ativa, consome o desafio, invalida os demais e registra evento de segurança. Uma tentativa sem acesso à caixa não consegue reivindicar a conta. Reenvios e tentativas continuam limitados.

O Angular oferece duas confirmações na inscrição, valida igualdade e limites no cliente e na API, permite revelar/ocultar as senhas, apresenta confirmação uniforme e reenvio. A página confirma sem pedir senha quando o cookie de navegador acompanha o link. Uma opção explícita de reivindicação permite ao titular escolher nova senha se estiver sem cookie ou se a credencial pendente for desconhecida.

## Consequências e limites

V1–V3 não mudam; V4 é aditiva. A estrutura permite `PENDING` com ou sem hash e exige hash/email verificado para `ACTIVE`. Linhas e senhas existentes permanecem intactas. O login recusa conta pendente. Um link obtido somente pela caixa postal não ativa a senha de quem iniciou remotamente o cadastro: falta o cookie HttpOnly do browser original. O titular pode concluir em outro browser definindo uma senha após o link. Se a caixa postal estiver comprometida, ou houver XSS/comprometimento do browser que criou a conta, a proteção não se aplica.

Argon2id recebe a senha em memória apenas pelo processamento da requisição; texto puro não é persistido, enviado ao worker SMTP ou registrado em logs. A intenção de e-mail e o cadastro agora compartilham a transação PostgreSQL via Outbox V5; o RabbitMQ recebe apenas UUID. A confirmação normal segue dependente da caixa postal. Outbox e Rabbit são implementados nos ADRs 0016–0019; MFA permanece no roadmap. O SMTP Brevo foi previamente aceito pelo relay, sem evidência de entrega final na caixa.

## Evidências e rastreabilidade

`AuthIntegrationTest` cobre limites, hash, login somente após ativação, confirmação sem senha, rejeição sem cookie, cookie HttpOnly, duplicatas sem cookie, reenvio, contas pendentes sem hash, pré-cadastro e reivindicação. `auth-page.spec.ts` cobre confirmação sem senha e fallback de reivindicação. `auth-browser-smoke.mjs` percorreu duas contas em abas distintas, selecionando a mensagem pelo destinatário e completando confirmação, login e recuperação. Veja a [matriz de rastreabilidade](../11-rastreabilidade-tecnica.md) e o [diário técnico](../10-diario-tecnico.md).
