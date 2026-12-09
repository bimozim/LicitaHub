# Requisitos não funcionais

| ID | Requisito | Critério na Fase 01 |
|---|---|---|
| RNF-01 | Reprodutibilidade | Wrapper com verificação SHA-256, parent Maven fixado, dependências diretas npm exatas e lockfile verificável com `npm ci` |
| RNF-02 | Segurança e privacidade | Segredos externos, erros sem detalhes internos, perfil local isolado e Actuator restrito e diagnóstico desativado sempre que `prod` estiver ativo |
| RNF-03 | Integridade e evolução do esquema | PostgreSQL 17, volume nomeado, Flyway versionado e Hibernate em `validate` |
| RNF-04 | Internacionalização e instantes | UTF-8 no cliente, Java, HTTP, Flyway e banco. UTC no JDBC e na serialização de datas |
| RNF-05 | Manutenibilidade e evidência | Testes automatizados, ADRs, guia da IDE e rastreabilidade com resultados observados |
| RNF-06 | Operação empresarial | SLOs, capacidade, cópias de segurança, restauração e observabilidade a definir antes da operação |

Futuras regras temporais deverão modelar fuso IANA e, quando necessário, data e hora civil na localidade de origem. A fase atual carece de campos temporais de negócio e de evidência de carga ou escalabilidade.

A auditoria da árvore npm inclui as dependências de desenvolvimento. O risco residual e o critério de atualização estão no [ADR de dependências npm](adr/0005-seguranca-dependencias-npm.md).

## Fase 02

| ID | Controle e evidência |
|---|---|
| RNF02-01 | Cookies restritos, mesma origem, sem cache e chaves provisionadas externamente em produção |
| RNF02-02 | Argon2id e digests de segredos opacos |
| RNF02-03 | Bloqueio, consumo condicional, revogação e constraints testados em PostgreSQL real |
| RNF02-04 | Limites compartilhados, respostas genéricas e correlação sem segredos |
| RNF02-05 | Interface responsiva com rótulos, foco nativo e regiões de erro e sucesso |
| RNF02-06 | Evidências de segurança rastreadas com ASVS como referência. Operação TLS e medição de carga pendentes no ambiente-alvo |
| RNF02-07 | Senhas são validadas no Angular e na API, codificadas com Argon2id antes da persistência e nunca retornadas nos contratos |
| RNF02-08 | O estado do usuário e a intenção de notificação ficam na mesma transação PostgreSQL. O transporte RabbitMQ é persistente, publica com confirmação e consome com ACK manual |
| RNF02-09 | A Outbox armazena payload de entrega somente criptografado com AES-GCM e chave independente externa. Mensagens Rabbit contêm apenas UUID do evento |
| RNF02-10 | Reenvio tem intervalo mínimo no backend, limitado sob lock da conta; a interface apresenta contagem regressiva, sem substituir a cota autoritativa do servidor |

[Modelo de ameaças e limites](12-autenticacao-e-seguranca.md)

RNF02-03 inclui ordenação das operações que afetam a sessão no navegador e rejeição de resultados de gerações antigas. RNF02-04 inclui isolamento das cotas compartilhadas por ação e limite específico aplicado antes da cota compartilhada. A SPA de identidade requer Web Locks e Web Storage para o marcador não sensível em contexto seguro.

Na recuperação, o código de quatro dígitos é gerado por `SecureRandom`, armazenado somente como HMAC-SHA-256 com chave externa ao banco, comparado em tempo constante e nunca gravado em logs. As operações concorrentes são serializadas por bloqueio da conta e desafio no PostgreSQL. A autorização subsequente é aleatória, digestada, curta e de uso único. O risco de espaço de busca (10.000 possibilidades) é compensado por prazo, três tentativas por código e cotas persistentes por conta, IP e aplicação; o OTP não autentica nem emite JWT. Produção deve avaliar seis dígitos e calibrar limites/capacidade.

A confirmação de cadastro associa um digest SHA-256 de uma prova aleatória de 256 bits ao usuário pendente (migration V4). A prova só existe em cookie HttpOnly, SameSite=Lax e Secure em produção no navegador que iniciou o cadastro. O link sem prova não ativa a senha potencialmente escolhida por terceiro; um titular que abriu o link em outro dispositivo pode reivindicar a conta definindo sua própria senha.
