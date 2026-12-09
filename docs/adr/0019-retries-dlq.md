# ADR 0019 — Retentativas limitadas e Dead Letter Queue

**Estado:** aceito e implementado na Fase 02.

## Contexto e decisão

Uma falha SMTP ou do broker não pode resultar em reenvio sem limite, especialmente no plano gratuito do Brevo. O publicador usa confirmação positiva/roteamento obrigatório. Falha ao publicar mantém o registro para retry e aplica atraso progressivo de 10, 20, 40, 80 e 160 segundos; cada mensagem tem no máximo seis tentativas de publicação. O consumidor mantém no máximo seis tentativas SMTP, backoff progressivo com teto de 300 segundos e não agenda novamente após expiração do desafio. Falha classificada permanentemente termina o evento e rejeita a mensagem sem requeue.

Falhas SMTP são distinguidas por categoria segura: autenticação/preparação é permanente; códigos SMTP 4xx são temporários e 5xx permanentes via respostas Angus SMTP; desconhecidos são temporários com limite fixo. O erro bruto do provider nunca é logado. Uma mensagem sem UUID válido ou falha permanente é encaminhada para `licitahub.notifications.email.dlq.v1`. A fila possui TTL de 14 dias e limite de 10.000 IDs.

## Prevenção de ciclo e recuperação

O consumidor usa ACK manual e, ao reter estado `DELIVERED`, ACK de duplicatas é idempotente no nível do evento. A Outbox recupera `PUBLISHING`/`PROCESSING` com lease vencida e `PUBLISHED` sem transição após dois minutos. Assim, indisponibilidade temporária do consumer pode provocar nova publicação; máximo de seis publicações impede ciclo sem limite. Expiração cancela o evento e limpa o payload.

## Alternativas e consequências

- Requeue imediato: risco de loop quente e consumo de recursos.
- Retry infinito: não controla quota SMTP e acumula payloads.
- Retry no broker com exchanges por atraso: mais topologia e estado operacional; o polling persistente na Outbox mantém uma única fonte de retry, com menor complexidade.

O desenho limita tentativas, mas não garante exactly-once. Falha depois do aceite SMTP e antes da gravação final pode repetir o e-mail após a recuperação. E-mails de confirmação e OTP podem duplicar durante essa janela, mas a elegibilidade evita enviar desafios expirados/substituídos e o uso do segredo permanece de uso único.
