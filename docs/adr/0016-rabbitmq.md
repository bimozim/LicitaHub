# ADR 0016 — RabbitMQ no processamento de notificações

**Estado:** aceito e implementado na Fase 02.

## Contexto

O envio assíncrono anterior usava uma fila de memória limitada. O processo podia encerrar ou rejeitar o trabalho após confirmar o cadastro/desafio no PostgreSQL, sem forma de recuperação. A arquitetura aprovada exige processamento resiliente sem separar o domínio em serviços.

## Problema

É necessário encaminhar notificações para SMTP após o commit, preservando o monólito, evitando perda silenciosa e limitando reenvios custosos no plano gratuito do Brevo.

## Alternativas

- Envio SMTP síncrono: simples, mas aumenta latência do request e mistura disponibilidade do cadastro com disponibilidade do provedor.
- Outbox PostgreSQL consultada diretamente pelo worker: evita o estado volátil, mas deixa o processamento sem broker durável e acoplado à consulta periódica.
- RabbitMQ com Spring AMQP e Outbox: acrescenta operação de broker, com filas duráveis, publisher confirms, ACK manual e consumidores no mesmo processo.
- Kafka, Redis ou microserviços: não necessários para a escala ou isolamento atual.

## Decisão

Usar RabbitMQ oficial `4.2.9-management-alpine`, fixado no Compose, e o starter `spring-boot-starter-rabbitmq` do BOM Spring Boot 4.2.0. A escolha é a integração Spring AMQP clássica via AMQP 0.9.1, compatível com `RabbitTemplate`, `@RabbitListener`, publisher confirms e ACK manual; `spring-boot-starter-amqp-rabbitmq` usa o cliente nativo AMQP 1.0 e não fornece esses contratos. O serviço é local e as portas AMQP 5672 e Management 15672 são publicadas somente em `127.0.0.1`. O broker usa usuário/senha exclusivos, vhost `licitahub` e volume nomeado `rabbitmq-data`. Filas e exchanges são duráveis; mensagens são persistentes. O broker e o cliente ficam no mesmo monólito modular.

O módulo declara exchange `licitahub.notifications.v1`, fila `licitahub.notifications.email.v1`, exchange DLX `licitahub.notifications.dlx.v1` e fila DLQ `licitahub.notifications.email.dlq.v1`. A DLQ limita-se a 10.000 mensagens e TTL de 14 dias. A interface administrativa não deve ser exposta fora do loopback no ambiente de desenvolvimento.

## Consequências e riscos

- A operação local exige RabbitMQ, credencial de desenvolvimento e volume persistente adicional.
- Uma indisponibilidade do broker não reverte a conta; a Outbox mantém a intenção e o publicador tenta novamente.
- RabbitMQ confirma persistência da mensagem em sua fila, mas não confirma entrega de e-mail.
- Filas em discos e backups podem conter identificadores de eventos; payload sensível não trafega no broker.
- Deve-se monitorar filas e DLQ antes de produção, além de provisionar backup, atualização, alertas e recuperação do broker.

## Evidência

`docker-compose.yml`, `NotificationTopology`, `NotificationOutboxPublisher`, `NotificationConsumer` e `AuthIntegrationTest` definem infraestrutura e prova de publicação/consumo. O teste Testcontainers usa o mesmo major e imagem fixada. A aceitação do SMTP continua dependente do provider e não representa entrega final.
