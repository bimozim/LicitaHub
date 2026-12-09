# Autenticação e segurança

A Fase 02 implementa identidade individual no monólito modular. Angular e API usam a mesma origem; o Access Token fica em memória, o Refresh Token fica em cookie HttpOnly e nenhum token de autenticação, senha ou OTP vai para `localStorage` ou `sessionStorage`. RBAC empresarial e isolamento de workspaces são aplicados no backend pelos módulos de domínio.

## Componentes

| Componente | Responsabilidade |
|---|---|
| `IdentitySecurity` | Spring Security, JWT, CSRF, Argon2id e chaves RSA. |
| `AuthController` | DTOs validados, respostas uniformes, rate limits, cookies e fronteira REST. |
| `AccountService` | Cadastro pendente, prova do navegador, verificação e reivindicação por e-mail. |
| `PasswordRecoveryService` | Emissão, limites, verificação/consumo de OTP, autorização temporária e redefinição transacional. |
| `RecoveryCrypto` | OTP via `SecureRandom`, HMAC-SHA-256 por finalidade/conta e comparação constante. A chave vem de `AUTH_RECOVERY_HMAC_KEY`. |
| `IdentityRepository` | JDBC explícito, bloqueios e persistência do domínio no PostgreSQL. Hibernate continua em `validate`. |
| `notifications` | `NotificationOutboxWriter`, cifragem AES-GCM, publisher RabbitMQ com confirm, consumidor manual ACK, elegibilidade sob lock e templates PT-BR. |
| Angular `auth/` | Telas Material, formulários reativos, Signals, interceptors, guards e coordenação de sessões. |

## Modelo de dados e migrations

V1 permanece a fundação. V2 contém `users`, `auth_sessions`, `refresh_tokens`, `account_tokens`, `security_events` e `auth_rate_limits`. V3 cria `password_recovery_challenges`, `password_recovery_authorizations` e `password_recovery_limits` e invalida antigos links de reset pendentes. V4 acrescenta `users.registration_proof_hash` para a prova de navegador. V1–V3 não são editadas. Há UUIDs, FKs, constraints, índices parciais/únicos e tempos `timestamptz`; Hibernate valida sem alterar esquema.

`password_recovery_challenges.code_mac` guarda HMAC de chave independente; não é possível testar todos os códigos offline somente com o banco. `password_recovery_authorizations.authorization_hash` guarda SHA-256 de um valor aleatório de 256 bits, expira em cinco minutos e tem consumo único. Buckets de rate limit guardam HMAC de identidade/escopo e contadores por hora. Retenção e expurgo atuais são técnicos e limitados; uma política de retenção para eventos e contas será necessária antes de produção.

## Contratos REST

Prefixo `/api/v1/auth`. Mutações do browser exigem CSRF. Respostas sensíveis têm `Cache-Control: no-store`; falhas públicas não revelam se a conta existe.

| Método e rota | Entrada | Resposta |
|---|---|---|
| POST `/registration` | `email`, `password`, `passwordConfirmation` | `202` uniforme; respostas sempre têm cookie HttpOnly (prova real para conta nova, decoy sem vínculo para duplicata) e `Retry-After: 60`. |
| POST `/email-verification-resends` | `email` | `202` uniforme; somente pendente elegível emite link. |
| POST `/email-verifications` | `token` e cookie `licitahub_registration` | `204`; ativa sem pedir senha novamente somente se token e prova do mesmo navegador forem válidos. |
| POST `/email-verifications/claim` | `token`, `newPassword`, `passwordConfirmation` | `204`; titular da caixa pode definir senha ao abrir link noutro dispositivo ou reivindicar pré-cadastro. |
| POST `/login` | `email`, `password` | `200`, JWT em JSON e cookie refresh HttpOnly. |
| POST `/refresh`, `/logout` | cookie refresh e, opcionalmente, `X-Session-ID` | Rotação ou revogação de sessão. |
| GET `/me`, `/sessions`; DELETE `/sessions/{id}` | Bearer e sessão ativa | Identidade e gestão das próprias sessões. |
| POST `/password-resets`, `/password-resets/resend` | `email` | `202` uniforme; código enviado quando conta elegível e limites permitem. |
| POST `/password-resets/otp/verify` | `email`, `code` | `200` com autorização restrita de redefinição ou erro genérico. |
| POST `/password-resets/confirm` | `authorization`, `newPassword`, `passwordConfirmation` | `204`; troca Argon2id, consome autorização e revoga sessões. |
| POST `/password-change` | Bearer, `currentPassword`, `newPassword` | `204`; altera senha e encerra sessões anteriores. |

## Cadastro e prevenção contra pré-sequestro

`AccountService.register` cria um segredo de navegador aleatório de 256 bits, persiste somente seu SHA-256 junto ao hash Argon2id e retorna o segredo apenas se o `INSERT ... ON CONFLICT DO NOTHING` inseriu uma nova conta. O controller o envia em cookie `HttpOnly; SameSite=Lax`, Secure em produção, com escopo `/api/v1/auth` e validade de 24 horas. Uma duplicata recebe o mesmo `202` e um cookie aleatório de decoy sem digest associado, não altera o hash e não dispara outro e-mail de cadastro. A presença do cookie não revela se a conta existia.

O link de confirmação fica no fragmento da URL e o Angular o remove do histórico. A confirmação comum submete somente o token; o navegador envia o cookie automaticamente. Assim, a pessoa que criou uma conta pendente com senha própria em endereço alheio não consegue ativar essa senha apenas porque o dono da caixa clicou no link. Se o link for aberto noutro navegador, o titular usa a opção de reivindicação e escolhe sua senha; esse caminho exige a prova de e-mail e substitui qualquer hash enquanto a conta segue pendente. Contas antigas sem prova também precisam de reivindicação. A senha nunca é solicitada novamente no fluxo normal.

O token de ativação dura 24 horas; o reenvio não muda a senha. O banco serializa consumo por linha do usuário; token expirado, consumido ou fora do estado pendente não ativa. Requerer o mesmo browser e e-mail torna o fluxo normal resistente a pré-sequestro remoto, mas a reivindicação em outro dispositivo pode exigir senha nova. Comprometimento da caixa postal ou do dispositivo continua fora da proteção deste passo.

## Recuperação OTP

`PasswordRecoveryService.request` aplica limites antes de consultar a conta, bloqueia a linha do usuário, verifica o intervalo de reenvio e invalida challenge/autorização anteriores. O código decimal tem 4 dígitos inclusive zeros à esquerda; `SecureRandom.nextInt(10_000)` e formatação `%04d` fornecem o espaço `0000–9999`. O HMAC inclui UUID do desafio, UUID do usuário, finalidade e código. `MessageDigest.isEqual` compara os MACs sem comparação ingênua variável. O OTP não é JWT, não abre sessão e não é aceito como bearer.

Política inicial implementada: validade 5 minutos; três tentativas incorretas por código; cooldown de reenvio 60 segundos; emissão até 5 por conta, 20 por IP e 1.000 por aplicação/hora; verificação até 10 por conta, 60 por IP e 600 por aplicação/hora. São contadores PostgreSQL cumulativos durante a janela e o reenvio não apaga a janela. E-mail e IP não são armazenados nos buckets: a chave externa HMAC deriva chaves escopadas. O limite global ainda requer instrumentação/capacidade em implantação; um volume coordenado distribuído pode atingir o teto e bloquear temporariamente solicitações legítimas.

OTP de quatro dígitos tem apenas 10 mil valores (aproximadamente 13,3 bits) e risco residual maior que seis dígitos (1 milhão; aproximadamente 19,9 bits). As compensações são expiração curta, três tentativas por challenge, rate limits persistentes por múltiplas dimensões, rotação/invalidação, HMAC secreto independente, uso único, autorização seguinte de 256 bits e revogação de todas as sessões. Se os limites e monitoramento não forem suficientes no ambiente real, elevar para seis dígitos antes de produção. A validação incorreta é persistida numa transação que retorna normalmente; só depois o controller converte o resultado vazio em erro HTTP, evitando rollback da tentativa.

Ao confirmar o código, o serviço bloqueia o usuário e o desafio, confere purpose/expiração/tentativas, consome o challenge e grava digest de autorização aleatória válida por cinco minutos. A transação de redefinição codifica senha com Argon2id, trava conta e autorização, atualiza senha/versão, consome o proof, invalida challenges e tokens de recuperação antigos, revoga sessões e registra evento. Uma segunda tentativa concorrente não reutiliza autorização. Falhas externas deixam a transação inteira sem alteração; códigos incorretos contabilizam tentativa.

## Sessões, autenticação e browser

Argon2id persiste senhas; `PasswordEncoder.matches` valida login. Para usuários desconhecidos/sem hash usa-se caminho de hash dummy para reduzir enumeração por tempo. Login aceita somente conta ativa e limites compartilhados protegem tentativas. Access JWT assimétrico dura 15 minutos e contém emissor/audiência/sessão; Refresh Token opaco é armazenado como hash e rotacionado com duração absoluta de até sete dias. Reuso revoga família e registra evento em transação. Logout e reset revogam Refresh Tokens imediatamente; um JWT já emitido pode continuar válido até 15 minutos, pois a API protegida padrão valida assinatura/claims sem consulta global. Operações sensíveis consultam sessão e estado da conta.

Angular mantém o access token e proof OTP de reset em Signals somente na memória. Não persiste senha, código, JWT ou autorização de redefinição em local/session storage. `AuthSession` sincroniza abas com Web Locks/BroadcastChannel e marcador não sensível. Cookies de refresh e cadastro são HttpOnly; CSRF e cookies usam mesma origem. O usuário deve usar HTTPS em produção. XSS ainda poderia executar ações em contexto de sessão apesar de HttpOnly; CSP, escaping, templates Angular e ausência de HTML confiado reduzem a superfície sem eliminar XSS.

## E-mail, operação e riscos

Templates de confirmação, OTP e alteração de senha são multipart texto/HTML PT-BR. `notification_outbox` persiste intenção na mesma transação do cadastro/desafio; o publicador encaminha UUID persistente com publisher confirm e o consumidor usa ACK manual. E-mail e conteúdo de uso único ficam cifrados no banco com AES-256-GCM e chave externa independente; RabbitMQ transporta só UUID. O consumidor verifica se desafio ainda está atual antes do envio. Payload é apagado nos estados terminais. Falhas usam até seis retries com backoff, classificação SMTP 4xx/5xx e DLQ limitada. Código/token nunca é registrado. A entrega é at-least-once e pode duplicar se SMTP aceitar antes de uma queda que impeça a gravação `DELIVERED`. A chave atual não possui `key_id`; rotação segura sem indisponibilidade exige key ring futuro.

RabbitMQ usa vhost `licitahub`, conta própria, volume persistente e portas publicadas em loopback. Mailpit segue alternativa local. Brevo no perfil dev exige `AUTH_SMTP_HOST=smtp-relay.brevo.com`, porta 587, STARTTLS obrigatório, autenticação e verificação TLS; `AUTH_SMTP_PASSWORD`, `AUTH_RECOVERY_HMAC_KEY` e `AUTH_OUTBOX_ENCRYPTION_KEY` permanecem fora do Git. Na validação anterior, conexão/autenticação TLS e aceitação de mensagem técnica foram confirmadas pelo relay. Esta implementação não realizou novo envio real; nem aceitação SMTP nem o teste anterior comprovam entrega à caixa ou remetente substituído.

Brevo gratuito pode temporariamente substituir endereço de remetente Gmail para mensagens transacionais, mas isso não é autenticação DKIM/DMARC do Gmail nem garantia de inbox. O teste aceito pelo SMTP não permitiu verificar nos logs/dashboards do Brevo qual endereço substituto foi usado ou se Gmail aplicou filtros. Não há contratação ou domínio dedicado nesta fase. Consulte [regras oficiais de remetente Brevo](https://help.brevo.com/hc/en-us/articles/14925263522578-Comply-with-Gmail-Yahoo-and-Microsoft-s-requirements-for-email-senders). Credenciais anteriormente expostas devem ser rotacionadas; os valores não são reproduzidos aqui.

Antes de produção, realizar rotação documentada de segredos legados, provisionar chaves RSA/HMAC/AES em secret manager, criar estratégia de key ring/versionamento, confirmar configuração SPF/DKIM/DMARC e sender, calibrar Argon2/rate limits com carga, monitorar e alertar filas/DLQ, aprovar retenção/expurgo e backups, validar HTTPS/CSP/headers/proxies confiáveis e recuperação de banco/broker. RBAC, multi-tenancy e MFA não são implementados.

Referências: [Spring Security CSRF](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html) · [OWASP ASVS](https://owasp.org/projects/ASVS) · [RFC 9700](https://www.rfc-editor.org/rfc/rfc9700.html#section-4.14) · [RFC 8725](https://www.rfc-editor.org/rfc/rfc8725.html)

## Revisão de segurança e produção — PROMPT 035

A cadeia HTTP da API envia CSP restritiva para respostas API, `Referrer-Policy`, `Permissions-Policy`, `X-Content-Type-Options` e proteção contra framing; HSTS é configurado para um ano sem `includeSubDomains`, e só é emitido em requisições HTTPS. Spring Actuator publica apenas health, com detalhes ocultos e porta de gerenciamento no loopback. CORS não está habilitado: a implantação prevista é same-origin. O servidor que entregar o HTML Angular ainda deverá aplicar CSP e cabeçalhos próprios; HTTPS/HSTS, proxy confiável e configuração cloud não foram homologados.

O armazenamento local rejeita symlinks no caminho dedicado e usa permissões POSIX 0700 para diretórios e 0600 para arquivos quando suportado. O download compara tamanho e SHA-256 persistidos antes de servir o conteúdo. PDF/PNG/JPEG continuam `NOT_SCANNED`; ClamAV é gratuito, mas requer daemon, base de assinaturas e memória adicional, incluindo pico durante reload. Não foi integrado ao limite atual de recursos; documentos não devem ser considerados livres de malware.

No NPM, a remediação atualizou `minimatch` para 11.0.10 e restringiu `tar` 8.0.2 ao `node-gyp`; o override global de `tar` quebrou a extração `pacote` no teste de toolchain e foi descartado. Resta uma vulnerabilidade alta transitiva em `pacote/node_modules/tar` 7.5.24, dependência de desenvolvimento; o audit de dependências de produção retornou zero. Remoção completa depende de versões compatíveis do consumidor ou de atualização coordenada do Angular CLI.

Limites de produção ainda exigem: CSP e TLS na borda que serve Angular, TLS/CA e proxies confiáveis para PostgreSQL/API, antivírus/limite de armazenamento, rotação de segredos, backups testados, alertas de filas/DLQ, quotas de upload/exportação calibradas e auditoria jurídica/administrativa de retenção e solicitações LGPD.
