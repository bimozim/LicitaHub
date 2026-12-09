# ADR 0015 — Recuperação de senha por OTP de quatro dígitos

**Estado:** aceito para a Fase 02 conforme Prompt 022.

## Contexto e problema

O fluxo anterior usava link de reset. A decisão aprovada pede código numérico de quatro dígitos e uma autorização separada, temporária e de uso único para redefinir a senha, preservando enumeração resistente, rate limiting, revogação de sessão e fluxo local Mailpit/Brevo.

## Alternativas

1. Manter link longo de uso único. Seguro e simples, mas não atende à experiência solicitada.
2. OTP de seis dígitos desde o início. Mais espaço de busca, mas diverge da decisão de produto aprovada.
3. OTP de quatro dígitos com limites fortes, segredo HMAC e autorização independente após prova. Escolhida, documentando risco residual e possibilidade de elevar para seis dígitos.
4. Persistir OTP como texto ou hash simples. Rejeitada porque o espaço de apenas 10.000 códigos permite busca offline do hash vazado.
5. Usar Redis/Kafka/RabbitMQ para rate limit/entrega. Rejeitada por adicionar infraestrutura sem necessidade demonstrada nesta fase.

## Decisão

`PasswordRecoveryService` cria código com `SecureRandom`, formato de quatro posições preservando zeros, validade cinco minutos, três tentativas, reenvio a cada 60 segundos e cotas por conta/IP/aplicação que persistem entre reenvios. `RecoveryCrypto` calcula HMAC-SHA-256 com chave independente em `AUTH_RECOVERY_HMAC_KEY`; usuário, purpose e UUID do desafio entram no MAC. A comparação usa `MessageDigest.isEqual`. Segredos não aparecem em logs.

V3 cria challenges, autorizações e buckets PostgreSQL com constraints, índices e timestamps timezone-aware; invalida links de reset antigos sem apagar usuários, sessões ou migrations aplicadas. Bloqueios de usuário/desafio serializam emissão, consumo e verificação. Tentativa inválida retorna normalmente da transação para persistir o contador antes do controller responder erro. OTP correto consome o challenge e grava somente SHA-256 de autorização randômica de 256 bits, com validade cinco minutos. A autorização não é token de sessão. Reset troca hash Argon2id, consome prova, invalida desafios, revoga sessões e registra evento em uma transação.

Templates MIME texto/HTML PT-BR são enviados pelo módulo `notifications` via Transactional Outbox e RabbitMQ, conforme ADRs 0016–0019. Mailpit continua local; Brevo fica configurável no perfil `dev` por ambiente, SMTP AUTH, porta 587, STARTTLS obrigatório e verificação do servidor. Credenciais não entram no Git. O OTP e destinatário do Outbox são cifrados com chave independente antes de persistir; mensagens contêm somente UUID. A entrega é at-least-once, não exactly-once.

## Consequências, falhas e riscos

Quatro dígitos têm 13,3 bits de espaço e seis dígitos 19,9 bits. A limitação a três tentativas por desafio, limites cumulativos, janela curta, invalidação por reenvio, HMAC secreto, autorização opaca de 256 bits e uso único reduzem o risco, mas não eliminam o benefício de seis dígitos. O teto global de envio por hora pode impedir temporariamente solicitações legítimas se for atingido; deve ser medido e calibrado. O prazo de autorização e o lock do usuário impedem corrida de consumo. Falha SQL desfaz a redefinição inteira; falha SMTP pode perder a mensagem pois a fila é volátil, e usuário solicita novo código respeitando o cooldown.

Links de reset existentes ficam inválidos a partir da V3. Destinatários com caixa comprometida, malware ou endpoint XSS podem capturar o código. Chave HMAC perdida impede a validação de desafios em andamento; rotacionar essa chave invalida OTPs ativos. V4 usa prova HttpOnly adicional para impedir ativar senha de cadastro pré-sequestrado sem solicitar senha novamente no fluxo normal; confirmação em outro navegador exige reivindicação por e-mail e senha escolhida pelo titular.

## Verificação

`RecoveryCryptoTest` cobre zeros à esquerda e escopo do MAC. `AuthIntegrationTest` cobre cadastro/prova de navegador, confirmação sem senha, OTP válido/inválido/expirado, tentativas, limite cumulativo, reenvio, autorização única, concorrência, sessão, reset, SMTP mockado e ausência de código/detalhe do provedor em logs. `DatabaseMigrationTest` aplica V1–V4 em PostgreSQL 17 via Testcontainers. Angular verifica colagem/formulário OTP, reenvio, confirmação sem senha e fallback de reivindicação. Builds de produção e jornada no navegador e SMTP real estão registrados no diário após execução.
