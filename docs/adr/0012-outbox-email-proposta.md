# ADR 0012 — Transactional Outbox para e-mail

**Estado:** substituído pelo ADR 0017. O texto abaixo registra a proposta original; a implementação vigente é descrita em [ADR 0017 — Transactional Outbox](0017-transactional-outbox.md).

## Problema e alternativas

A fila atual de AccountMail só existe na memória. O processo pode morrer antes de enfileirar o trabalho efetivo, depois do commit do desafio e antes do SMTP, ou depois de enviar e antes de conhecer o resultado. SMTP síncrono no request aumentaria latência, acoplamento e risco de enumeração. Um broker adicionaria outro sistema sem tornar atômicos o commit PostgreSQL e o envio externo. Recomenda-se avaliar um Outbox PostgreSQL dentro do domínio identity quando a durabilidade se tornar requisito.

## Modelo proposto

Uma futura migração pode criar `account_email_outbox` com UUID de mensagem, referência ao desafio e finalidade, estado `PENDING`, `LEASED`, `SENT`, `FAILED` ou `EXPIRED`, número de tentativas, próximo horário de execução, prazo do desafio, identificador da concessão, prazo da concessão e diagnóstico sanitizado. Usar unicidade por desafio e finalidade, índice parcial para trabalhos pendentes e índice para concessões vencidas. O evento deve ter payload versionado e criptografado, identificador da chave e nonce único.

## Transações, concorrência e falhas

1. O produtor cria o desafio com hash e grava o trabalho de entrega na mesma transação PostgreSQL. Falha em qualquer gravação causa rollback das duas. Ao confirmar, o trabalho está durável. O contrato público continua genérico.
2. Cada processador seleciona um lote limitado elegível com `FOR UPDATE SKIP LOCKED` e marca uma concessão em transação curta. Faz SMTP fora da transação. Antes do envio verifica prazo, finalidade e estado do desafio. O trabalho é encerrado se o token venceu, foi consumido ou se tornou inelegível.
3. O resultado atualiza a linha condicionada ao identificador da concessão. Uma concessão vencida pode ser reclamada. Limites de tempo da operação SMTP devem ser menores que a concessão. O identificador impede que um worker antigo confirme uma nova concessão, mas não impede que uma chamada SMTP já iniciada termine.
4. Erros transitórios usam backoff exponencial com jitter, por exemplo base de 30 segundos, teto de 10 minutos e limite inicial de cinco tentativas, sempre antes da expiração. Erros permanentes, falhas de criptografia e esgotamento vão para estado terminal com alerta. Reprocessamento operacional exige distinguir problema recuperável de endereço inválido e nunca reativar um desafio expirado.

## Idempotência e proteção

O desenho oferece tentativas **at-least-once** enquanto o trabalho estiver válido. Se o SMTP aceitar a mensagem e o worker cair antes de confirmar, a mesma mensagem pode chegar de novo. Usar o UUID de outbox como chave de idempotência quando o provedor aceitar, e um Message-ID estável para correlação. SMTP padrão não garante deduplicação. O reenvio da mesma mensagem usa o mesmo link, e o consumo permanece protegido pela transação do desafio.

O hash do desafio não pode reconstruir o token para envio. Como proposta, criptografar destinatário e conteúdo que permita reconstruir o link com AEAD de biblioteca reconhecida, por exemplo AES-GCM com envelope de chaves, chave gerenciada fora do banco e distinta da chave JWT. Vincular o identificador e a finalidade à autenticação do envelope, restringir acesso aos workers, remover payload do trabalho ao terminar e evitar cópia em logs ou métricas. Validar rotação de chaves e proteção de backups antes de adotar o modelo.

Como ponto inicial para discussão, apagar o payload do Outbox logo após estado terminal e reter apenas metadados sanitizados por sete dias para diagnóstico. Uma política aprovada deve cobrir também backups. Sessões e históricos de refresh devem ser preservados durante a janela necessária à detecção de replay, e eventos devem ter prazos aprovados de acordo com a finalidade. Expurgos futuros devem usar lotes e índices, levando em conta FKs e auditoria. Nenhum prazo de retenção novo foi aplicado nesta consolidação.

O resultado mantém PostgreSQL e monólito modular. Adiciona um produtor transacional, processador e rotina de limpeza, além do custo de operar chaves, prazos e alertas. Esta proposta não contém migração executável, worker nem dependência adicional. [Transactional Outbox](https://docs.aws.amazon.com/prescriptive-guidance/latest/cloud-design-patterns/transactional-outbox.html) · [PostgreSQL 17 e bloqueios](https://www.postgresql.org/docs/17/sql-select.html#SQL-FOR-UPDATE-SHARE)
