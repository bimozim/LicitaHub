# Ambiente de desenvolvimento

Siga o roteiro do [README](../README.md). O `.env` é um arquivo local de shell e de interpolação do Compose. Use sintaxe compatível com Bash e mantenha o arquivo privado. O Spring Boot não carrega automaticamente o `.env`. Ele recebe variáveis do processo via shell ou configuração de execução da IDE. O Compose carrega o arquivo da raiz para sua interpolação.

| Ambiente | Banco e configuração | Diagnóstico |
|---|---|---|
| `dev` | PostgreSQL e RabbitMQ Compose, além de variáveis de banco, broker, chaves e SMTP | API local em 8080 e Actuator em 8081 |
| `test` | `@ServiceConnection` aponta ao PostgreSQL descartável e Testcontainers executa RabbitMQ na integração de identidade | Rabbit desativado em testes sem jornada de mensagens; perfil de integração o configura dinamicamente |
| `prod` | Banco, RabbitMQ, chaves e SMTP fornecidos pelo ambiente | Rota de diagnóstico ausente e Actuator no loopback |

`DEMO_WORKSPACE_ENABLED` controla a criação e o acesso a workspaces empresariais isolados de demonstração. O perfil dev usa `true` por padrão para desenvolvimento local; prod usa `false`. Workspaces demo não têm CNPJ e convites para e-mails externos são bloqueados no backend.

Use `SPRING_PROFILES_ACTIVE` para escolher o perfil quando executar o JAR. O servidor Angular está disponível em 4200. Alinhe `proxy.conf.json` com o destino se precisar mudar a porta HTTP do Spring. A porta de gerenciamento pode ser configurada com `MANAGEMENT_SERVER_PORT`.

## IntelliJ IDEA

1. Abra a raiz e importe `backend/pom.xml` como projeto Maven.
2. Selecione JDK 21 no SDK do projeto e no executor Maven. Nas configurações Maven, selecione o Wrapper do projeto.
3. Crie uma configuração local para `LicitaHubApplication` com diretório de trabalho `backend/`. No campo de variáveis de ambiente, adicione `SPRING_PROFILES_ACTIVE=dev`, `POSTGRES_PASSWORD` e os mesmos valores de `POSTGRES_DB`, `POSTGRES_USER` e `POSTGRES_PORT` usados pelo Compose. Mantenha desativada a opção de salvar essa configuração como arquivo compartilhado. Pelo terminal integrado, você também pode carregar o `.env` como no README.
4. Configure Node 22 para o npm e use o script `start` de `frontend/package.json`, ou execute os comandos pelo terminal integrado.

## Docker e recuperação

```bash
docker version
docker compose config --quiet
docker compose up -d --wait
docker compose ps
docker compose exec -T postgres psql -U licitahub -d licitahub -c 'SHOW server_version;'
docker compose exec -T postgres psql -U licitahub -d licitahub -c 'SELECT version, success FROM licitahub.flyway_schema_history;'
```

Ajuste usuário e banco conforme o `.env`. A consulta ao histórico exige uma inicialização bem-sucedida do back-end. Se o executor restringir o socket, use um terminal autorizado. Para Docker Desktop em Linux no contexto `desktop-linux`, quando a descoberta automática pelo Testcontainers falhar, use `DOCKER_HOST="unix://$HOME/.docker/desktop/docker.sock" TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock ./mvnw clean verify` a partir de `backend/`. Esses parâmetros são locais ao processo. Preserve as permissões do socket.

Se 5432 estiver ocupada, altere apenas `POSTGRES_PORT` e reaplique o Compose. O volume mantém os dados entre reinícios. As credenciais de inicialização são aplicadas quando o diretório do banco está vazio. Para rotacionar a credencial do volume existente, pare o back-end primeiro e conecte-se ao PostgreSQL com um papel autorizado. Use o comando interativo `\password` do `psql` para alterar a senha do papel, evitando colocar a senha em argumentos ou no histórico do shell. Atualize o `.env` privado e as variáveis da IDE, reaplique `docker compose up -d --wait` e reinicie o back-end. O health check do Compose é TCP local e sinaliza prontidão do servidor. Confirme a autenticação do novo processo Spring pelo Actuator e pelo diagnóstico. Use `docker compose stop` para parar o serviço preservando o volume.

A porta externa continua configurável por `POSTGRES_PORT`. A configuração local persistente fica no `.env` ignorado pelo Git. A execução diária dispensa arquivos previamente preparados em diretórios temporários.

## Autenticação local no IntelliJ IDEA

Em um terminal na raiz:

```bash
docker compose config --quiet
docker compose --profile mail up -d --wait postgres rabbitmq mailpit
set -a
source ./.env
set +a
cd backend
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Em outro terminal:

```bash
cd frontend
npm ci
npm start
```

Abra `http://localhost:4200/entrar` e a caixa local em `http://localhost:8025`. A interface de administração do RabbitMQ está em `http://localhost:15672`; fica vinculada a loopback e requer credenciais privadas do `.env`. As portas são 5672 (AMQP) e 15672 (console), configuráveis por `RABBITMQ_PORT` e `RABBITMQ_MANAGEMENT_PORT`. O Compose mantém `rabbitmq-data`; não use `down -v`. Cadastre um endereço de teste e abra o link no mesmo navegador: a confirmação normal não pede novamente a senha. Se abrir em outro dispositivo, use a opção de reivindicação para definir uma senha própria. O fluxo de recuperação recebe OTP na tela `/recuperar-senha`, valida em `/codigo-recuperacao` e define senha em `/nova-senha`. Se mudar a porta da SPA ou usar outro host, configure `AUTH_FRONTEND_ORIGIN` com a origem exata. O Spring não carrega `.env` automaticamente: exporte as variáveis no terminal (`set -a; source ./.env; set +a`) ou configure-as na execução do IntelliJ.

O arquivo local deve conter `AUTH_OUTBOX_ENCRYPTION_KEY` (32 bytes aleatórios codificados em Base64), `RABBITMQ_DEFAULT_PASS` (senha exclusiva do broker) e `RABBITMQ_DEFAULT_VHOST=licitahub`. Não reutilize a chave HMAC do OTP, JWT ou a senha SMTP. Para selecionar Mailpit no perfil `dev`, configure `AUTH_SMTP_HOST=127.0.0.1`, `AUTH_SMTP_PORT` com a porta de host mostrada por `docker compose port mailpit 1025`, `AUTH_SMTP_AUTH=false`, `AUTH_SMTP_STARTTLS_ENABLE=false`, `AUTH_SMTP_STARTTLS_REQUIRED=false` e um remetente local. `MAILPIT_SMTP_PORT` altera somente a porta publicada pelo Compose e não a porta usada pelo Brevo. Nesta sessão, o container Mailpit já existente foi preservado e publica SMTP em `587` e a UI em `8025`; o `.env`/Compose atual define a porta SMTP do Mailpit como `1025` para a próxima criação do container. O profile `prod` requer `AUTH_SMTP_HOST`, porta 587 por padrão, autenticação e STARTTLS verificado. O perfil local atual continua apontando ao Brevo, portanto não se deve esperar mensagens desse perfil no Mailpit.

Gere a chave de cifragem uma vez no `.env`, sem mostrar o valor:

```bash
python3 - <<'PY'
from pathlib import Path
import base64, secrets
p = Path('.env')
lines = p.read_text(encoding='utf-8').splitlines()
if not any(line.startswith('AUTH_OUTBOX_ENCRYPTION_KEY=') and line.split('=', 1)[1] for line in lines):
    lines = [line for line in lines if not line.startswith('AUTH_OUTBOX_ENCRYPTION_KEY=')]
    lines.append('AUTH_OUTBOX_ENCRYPTION_KEY=' + base64.b64encode(secrets.token_bytes(32)).decode())
    p.write_text('\n'.join(lines) + '\n', encoding='utf-8')
    p.chmod(0o600)
print('Chave de cifragem local pronta; valor não exibido.')
PY
```

Na produção, o envelope não possui `key_id`; antes de rotacionar a chave sem indisponibilidade deve ser implementado key ring/versionamento e migrados os eventos pendentes. Até lá, drene a Outbox e confirme ausência de eventos não terminais antes da rotação. Payloads são removidos quando o evento termina; metadados entregues/cancelados ficam 30 dias, falhas permanentes 90 dias e a DLQ de IDs tem TTL máximo de 14 dias/capacidade de 10.000 mensagens. Backups criptografados também precisam de acesso à chave externa correspondente.

## Chave local de HMAC do OTP

`AUTH_RECOVERY_HMAC_KEY` deve conter ao menos 32 bytes aleatórios codificados Base64 URL-safe. Gere uma vez em `.env` (não imprima nem versione o valor):

```bash
python3 - <<'PY'
from pathlib import Path
import secrets

path = Path('.env')
lines = path.read_text(encoding='utf-8').splitlines()
if not any(line.startswith('AUTH_RECOVERY_HMAC_KEY=') and line.split('=', 1)[1] for line in lines):
    lines = [line for line in lines if not line.startswith('AUTH_RECOVERY_HMAC_KEY=')]
    lines.append('AUTH_RECOVERY_HMAC_KEY=' + secrets.token_urlsafe(48))
    path.write_text('\n'.join(lines) + '\n', encoding='utf-8')
    path.chmod(0o600)
print('Chave HMAC local pronta; valor não exibido.')
PY
```

Uma chave diferente torna códigos já emitidos inválidos. Não use chave de teste ou chave JWT como HMAC; em produção use secret manager e processo de rotação separado.

### SMTP de desenvolvimento: Mailpit ou Brevo

O `.env.example` mantém Mailpit como padrão: `127.0.0.1:1025`, sem autenticação e sem TLS. Para selecionar o Brevo local, o `.env` privado está preparado com `smtp-relay.brevo.com:587`, usuário SMTP, autenticação e STARTTLS obrigatório, além do nome/endereço remetente escolhido. A chave SMTP fica somente em `AUTH_SMTP_PASSWORD`. O `.env` é ignorado pelo Git e tem permissão local restrita; nunca informe a chave em argumento de comando ou nesta conversa.

Para inserir a chave sem ecoá-la no terminal, execute na raiz do repositório:

```bash
python3 - <<'PY'
from getpass import getpass
from pathlib import Path
import shlex

path = Path('.env')
secret = getpass('Chave SMTP Brevo (entrada oculta): ')
lines = [line for line in path.read_text(encoding='utf-8').splitlines()
         if not line.startswith('AUTH_SMTP_PASSWORD=')]
lines.append('AUTH_SMTP_PASSWORD=' + shlex.quote(secret))
path.write_text('\n'.join(lines) + '\n', encoding='utf-8')
path.chmod(0o600)
print('Chave salva localmente sem exibição.')
PY
```

O perfil `dev` usa as variáveis SMTP acima. Para voltar ao Mailpit, ajuste no `.env` `AUTH_SMTP_HOST=127.0.0.1`, `AUTH_SMTP_PORT=1025`, `AUTH_SMTP_AUTH=false`, `AUTH_SMTP_STARTTLS_ENABLE=false` e `AUTH_SMTP_STARTTLS_REQUIRED=false`; as credenciais ficam inativas nesse modo. Em seguida reinicie o Spring Boot.

O Brevo informa que pode substituir temporariamente endereços remetentes gratuitos, incluindo Gmail, também para mensagens transacionais. O domínio de envio poderá aparecer como `t-sender-sib.com`; é uma medida temporária e o destinatário pode não reconhecer o endereço. Isso não equivale a autenticar o Gmail do remetente nem elimina o risco de reputação/entrega. Nesta validação, STARTTLS, identidade TLS e autenticação SMTP foram aceitos; o relay também aceitou uma mensagem técnica neutra ao Gmail autorizado. O aceite SMTP não confirma que a mensagem chegou à caixa nem qual remetente substituto foi aplicado. O desenvolvedor deve confirmar o recebimento no Gmail e a substituição no painel/log transacional do Brevo. [Política de remetentes Brevo](https://help.brevo.com/hc/en-us/articles/14925263522578-Comply-with-Gmail-Yahoo-and-Microsoft-s-requirements-for-email-senders)

### Diagnóstico de `@use '@angular/material'`

Não execute `npm ci` enquanto `ng serve` estiver ativo. `npm ci` remove e recria `node_modules`; o processo já carregado pode reter referências ou cache de resolução antigos. Antes de reinstalar dependências, encerre o Angular, execute `npm ci`, confira `npm ls @angular/material @angular/cdk` e inicie `npm start` novamente. Se o compilador reportar dependência ou importação que existe no disco, pare e reinicie `ng serve` para reconstruir o grafo e o pré-bundle. Não remova o Angular Material para contornar esse erro.

O incidente local foi associado ao estado incremental antigo do `ng serve`, não a versões ausentes. O processo Angular da porta 4200 tinha um grafo de compilação obsoleto: seu log repetia `Could not resolve "./auth-page"` mesmo com `auth-page.ts` presente. A nova instância detectou o cache de dependências antigo, reotimizou o pré-bundle e compilou. A mensagem exata do `@use` não apareceu no log preservado do processo anterior, então não há evidência de que o arquivo Sass ou o tema Material precisem de alteração.

Os registros npm locais mostram duas execuções de `npm ci` concluídas às 00:35 e 00:37 no fuso local. O processo Angular atual iniciou às 00:41:57. Portanto, esses `npm ci` não foram executados enquanto esse processo servia a porta 4200. `@angular/material` e `@angular/cdk` estão ambos em 21.2.14, `sass` em 1.97.3, e coincidem com `package-lock.json`. `npm ci --dry-run --ignore-scripts --no-audit --no-fund` e o build de produção passaram. O lockfile não foi alterado.

Para diagnosticar: confira `npm ls`, valide o lockfile sem instalar com `npm ci --dry-run` e rode `npm run build`. Se o build limpo passar, mas o servidor ativo continuar reportando caminho inexistente, encerre somente o `ng serve` do LicitaHub e inicie novamente na porta 4200. Não apague o cache global do npm nem altere versões sem evidência de inconsistência.

### Produção

Monte chaves RSA de pelo menos 2048 bits fora do repositório. Configure `AUTH_PRIVATE_KEY_FILE` para a chave privada PKCS#8, `AUTH_PUBLIC_KEY_FILE` para a pública X.509 e, durante rotação, `AUTH_PREVIOUS_PUBLIC_KEY_FILE` para a pública anterior. A origem deve ser HTTPS em `AUTH_FRONTEND_ORIGIN`. Configure `AUTH_ISSUER`, `AUTH_MAIL_FROM` e as variáveis `AUTH_SMTP_*` fornecidas pelo operador/provedor. Não reutilize a credencial SMTP do Brevo em produção sem aprovação e gestão de segredos apropriada. Proteja arquivos e credenciais com controles do ambiente. O Actuator mantém o health básico do processo e do banco. A entrega de e-mail precisa de verificação operacional separada.

O serviço de captura local é opcional e vinculado ao loopback. O teste de navegador inicia contêineres descartáveis próprios. [Plano de testes](09-plano-de-testes.md)

### Validação manual da consolidação

Use `http://localhost:4200/cadastro`, `http://localhost:4200/entrar`,
`http://localhost:4200/sessoes` e a captura local `http://localhost:8025`.
Use a mesma grafia da parte local no cadastro, login e recuperação. Abra duas
abas no mesmo perfil do navegador, recarregue ambas em Sessões, alterne para
outra conta em uma aba e tente alterar a senha pela aba antiga. Ela deve exigir
novo login. Em seguida, revogue a sessão atual e verifique que recarregar
`/sessoes` não a restaura. Use navegador com Web Locks, Web Storage e origem
segura. Loopback em Chrome, como no teste automatizado, atende ao ambiente local.
