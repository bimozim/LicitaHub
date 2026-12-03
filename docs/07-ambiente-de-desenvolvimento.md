# Ambiente de desenvolvimento

Siga o roteiro do [README](../README.md). O `.env` é um arquivo local de shell e de interpolação do Compose. Use sintaxe compatível com Bash e mantenha o arquivo privado. O Spring Boot não carrega automaticamente o `.env`. Ele recebe variáveis do processo via shell ou configuração de execução da IDE. O Compose carrega o arquivo da raiz para sua interpolação.

| Ambiente | Banco e configuração | Diagnóstico |
|---|---|---|
| `dev` | PostgreSQL Compose e variáveis `POSTGRES_*` | API local em 8080 e Actuator em 8081 |
| `test` | `@ServiceConnection` aponta ao PostgreSQL descartável | Contrato MVC testável e conector do Actuator desativado quando `prod` está ausente |
| `prod` | `DATABASE_URL`, `DATABASE_USER` e `DATABASE_PASSWORD` externos | Rota de diagnóstico ausente e Actuator no loopback |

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
