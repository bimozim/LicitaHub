# Requisitos funcionais

| ID | Requisito | Estado |
|---|---|---|
| RF-01 | Consultar o contrato de diagnóstico em desenvolvimento por HTTP | Implementado |
| RF-02 | Exibir carregamento, confirmação ou falha com opção de nova tentativa | Implementado |
| RF-03 | Padronizar erros MVC da API preservando os códigos HTTP | Implementado |
| RF-04 | Gerir empresas, workspaces pessoal e de demonstração e permissões por vínculo | Implementado; permissões e isolamento são verificados no backend |
| RF-05 | Consultar contratações abertas reais do PNCP, filtrar, paginar, iniciar simulações privadas e monitorar compatibilidade por workspace | Catálogo e monitoramento implementados; homologação real do PNCP depende da disponibilidade externa |
| RF-06 | Gerir documentos, habilitação, propostas comerciais, contratos administrativos, agenda e notificações | Implementado; agenda deriva prazos dos módulos de origem e mantém tarefas por workspace |
| RF-07 | Produzir indicadores, relatórios e auditoria de operações | Implementado para dashboard gerencial e relatórios atuais; métricas usam registros do workspace e respeitam permissões |

A matriz de evidências está em [rastreabilidade técnica](11-rastreabilidade-tecnica.md).

## Fase 02

| ID | Requisito | Estado |
|---|---|---|
| RF02-01 | Cadastro com e-mail, senha e confirmação, ativação protegida por link e prova de navegador, reenvio seguro e recuperação de cadastros pendentes | Implementado |
| RF02-02 | Login, logout e consulta da identidade autenticada | Implementado |
| RF02-03 | Renovação, rotação e revogação por reutilização | Implementado |
| RF02-04 | Listar e revogar sessões próprias | Implementado |
| RF02-05 | Recuperação por OTP de quatro dígitos, autorização temporária de redefinição, alteração de senha e revogação das sessões anteriores | Implementado |
| RF02-06 | Limitar abuso e registrar eventos de segurança | Implementado |
| RF02-07 | Fornecer identificador estável para autorização | Implementado; RBAC e isolamento multi-tenant estão descritos no requisito RF-04 |

[Contratos e fluxos](12-autenticacao-e-seguranca.md)

Na consolidação, RF02-03 e RF02-04 preservam a identidade de cada aba durante operações concorrentes. RF02-01 e RF02-05 aplicam cooldown também no servidor. O registro da conta/desafio e sua intenção de e-mail persistem atomicamente na Outbox; RabbitMQ e SMTP operam depois do commit.

O OTP de recuperação vence em cinco minutos, permite três tentativas e usa limite mínimo de reenvio de 60 segundos. Os limites cumulativos por identidade, IP e aplicação persistem entre reenvios. A confirmação normal de cadastro utiliza cookie HttpOnly vinculado ao navegador que iniciou a inscrição; abertura do link em outro dispositivo permite reivindicação explícita com nova senha.
