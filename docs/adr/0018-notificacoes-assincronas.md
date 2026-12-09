# ADR 0018 — Processamento assíncrono de notificações

**Estado:** aceito e implementado na Fase 02.

## Contexto

Cadastro e recuperação precisam responder sem aguardar provedor SMTP. Os dados de confirmação e OTP são sigilosos e os desafios podem ser invalidados antes do envio.

## Decisão

O pacote `notifications` mantém a topologia, cifragem do payload, publicação, consumo, templates PT-BR e política de retenção. O domínio `identity` conhece somente `IdentityNotificationPort`; a validação de atualidade é exposta pelo contrato `NotificationEligibility`. Isso mantém alta coesão e evita dependência de serviços de identidade sobre RabbitMQ/SMTP.

O publicador envia mensagem persistente com `messageId=outbox UUID` e corpo UUID. Publisher confirm correlacionado e mensagens retornadas são verificados. O listener usa ACK manual, marca o estado no PostgreSQL e só então confirma ao Rabbit. Mensagem duplicada cujo evento está terminal não dispara outro envio. O cadastro informa que a solicitação foi registrada/processada em segundo plano, sem afirmar entrega.

## Alternativas

- E-mail dentro dos controllers: acoplamento HTTP/SMTP e latência.
- Evento somente após commit em `@TransactionalEventListener`: simples, mas volátil durante indisponibilidade/crash.
- Código de e-mail dentro do módulo identity: reduziria classes, mas misturaria transporte com regras de conta.

## Consequências e limitações

O resultado SMTP aceito é somente handoff ao relay; não garante inbox, ausência de rejeição posterior nem posicionamento fora do spam. Requisições de cadastro têm resposta genérica. O destinatário e segredo aparecem apenas em payload cifrado na Outbox e em memória de processo. Logs registram UUID e categorias fixas, nunca endereço, OTP, token, senha, chave ou mensagem do provider.

`NotificationEmailSender` reconstrói templates de texto/HTML; links usam a origem canônica de configuração e escapam conteúdo interpolado. A chave de cifragem única requer drenagem prévia da Outbox para rotação, até implementar `key_id`. Testes usam JavaMailSender mockado, PostgreSQL/Rabbit Testcontainers e Mailpit apenas na jornada local; não enviam ao Brevo automaticamente.
