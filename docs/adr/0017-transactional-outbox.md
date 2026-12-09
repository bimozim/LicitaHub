# ADR 0017 — Transactional Outbox PostgreSQL

**Estado:** aceito e implementado na Fase 02.

## Contexto e problema

O cadastro ou desafio de recuperação e o encaminhamento de uma mensagem são duas escritas em sistemas distintos. Sem transação distribuída, uma falha entre commit do PostgreSQL e publicação no RabbitMQ pode perder a solicitação. Enviar SMTP dentro da transação prolongaria locks e não tornaria SMTP parte do commit.

## Alternativas

- Inserção no banco seguida de envio em memória: volátil, aceita perda em crash.
- SMTP síncrono antes/depois do commit: não é atomicamente coordenável, pode atrasar request ou enviar antes de rollback.
- Outbox relacional com polling: grava evento no mesmo commit e recupera por processo periódico.
- Transação distribuída/XA: incompatível com SMTP e desproporcional.

## Decisão

V5 cria `notification_outbox` com UUID, tipo, referência ao desafio, estado, timestamps UTC, tentativas de publicação e entrega, lease, próximo retry, payload cifrado e código sanitizado de falha. Índices parciais apoiam a seleção dos estados pendentes. O publicador usa lote pequeno e `FOR UPDATE SKIP LOCKED`, marca `PUBLISHING` e lease na transação, publica fora dela, e só transita para `PUBLISHED` após publisher confirm e ausência de mensagem retornada. Falhas condicionais retornam para `RETRY`; leases expiradas são recuperadas. O consumer confirma manualmente depois de persistir o estado.

`AccountService.register`, reenvio de confirmação, `PasswordRecoveryService.request/reset` e `SessionService.changePassword` chamam `IdentityNotificationPort` com propagation `MANDATORY`. A conta/token/desafio, evento de segurança e Outbox participam da mesma transação PostgreSQL. O payload no banco é cifrado por AES-256-GCM; chave Base64 de 32 bytes vem de `AUTH_OUTBOX_ENCRYPTION_KEY`, separada de HMAC, JWT e SMTP. A chave atual não contém `key_id`; rotação sem indisponibilidade requer uma evolução de key ring antes de produção.

O envelope usa nonce aleatório de 96 bits, tag de 128 bits e AAD vinculado a UUID, tipo e referência. A mensagem Rabbit contém apenas o UUID do evento. O consumidor recupera o payload e confere a validade atual do token/OTP imediatamente antes de enviar. Encerramento limpa payload cifrado. Estados entregues/cancelados retêm metadados por 30 dias; falhas permanentes, 90 dias.

## Garantias e limitações

A persistência atômica garante que intenção e alteração de domínio são confirmadas juntas. RabbitMQ e SMTP não participam da transação. A semântica é **at-least-once**, não exactly-once. Se SMTP aceitar e o processo cair antes de `DELIVERED`, após lease e republicação a mensagem pode ser duplicada. O SMTP padrão não oferece deduplicação confiável. O evento de alteração de senha contém apenas aviso, sem senha.

## Testes e consequências

`V5`, `AccountService`, `PasswordRecoveryService`, `SessionService`, `NotificationOutboxWriter`, `NotificationOutboxStore` e Testcontainers são componentes. A suite inclui rollback e confirmação assíncrona. Indisponibilidade de broker/SMTP é limitada por backoff e tentativas, sem loops ilimitados. A retenção não se aplica automaticamente a backups; a operação deve manter e proteger a chave de cifragem correspondente.
