# Roadmap

| Horizonte | Entrega | Estado |
|---|---|---|
| Fase 01 | Monorepo, back-end Spring, cliente Angular, PostgreSQL e Flyway, diagnóstico, documentação e validação | Encerrada com validação manual do desenvolvedor |
| Consolidação da Fase 01 | Spring Boot 4.2.0 e JUnit 6, isolamento de profiles, regressões e remediação compatível da árvore npm | Concluída |
| Integração PNCP | Catálogo autenticado de contratações abertas, sincronização diária paginada via RabbitMQ, acompanhamento do estado, itens/documentos públicos e início de simulação privada | Implementado. Homologação real limitada pendente: consulta de 05/12/2026 retornou HTTP 503. Operação da allowlist administrativa também pendente |
| Fase 02 | Identidade individual, autenticação, recuperação e sessões | Implementada e aguarda validação manual do fluxo consolidado |
| Consolidação da Fase 02 | Outbox PostgreSQL, RabbitMQ, confirmação, consumidor, cooldown backend, retry e DLQ | Implementada; aguarda validação funcional do desenvolvedor |
| Evolução operacional de e-mail | Observabilidade de filas, alertas, painel/reprocessamento controlado de DEAD e key ring com `key_id` | Planejada antes de produção |
| Templates e entrega assíncrona | Templates PT-BR de confirmação, OTP e aviso de alteração; Transactional Outbox, RabbitMQ e Mailpit/Brevo selecionáveis | Implementados; SMTP não garante entrega final e duplicidade é possível na janela de falha após aceite |
| SMTP Brevo no ambiente local | SMTP gratuito com Mailpit mantido como alternativa | STARTTLS, certificado, autenticação e aceite do relay foram confirmados anteriormente; esta rodada não realizou envio real adicional. A entrega à caixa Gmail e substituição efetiva do remetente ainda dependem de validação do desenvolvedor; remetente Gmail pode ser temporariamente substituído |
| Recuperação por código OTP | Código de recuperação numérico com limites, HMAC e autorização de redefinição de uso único | Implementado com código de quatro dígitos, HMAC, limites e V3; testar envio externo e calibrar quatro versus seis dígitos antes de produção |
| Prova de navegador para cadastro | Evitar ativação de credencial de pré-cadastro sem pedir senha novamente no fluxo normal | Implementada com cookie HttpOnly e digest V4; link aberto em outro dispositivo exige reivindicação com senha escolhida pelo titular |
| Evolução da autenticação | Autenticação multifator (MFA) | Planejada. Depende de desenho e aprovação |
| Base empresarial | Workspaces pessoal, empresa e demonstração, equipe, convites e RBAC inicial | Implementada; aguarda homologação manual e hardening |
| Monitoramento de licitações | Perfis por workspace, correspondência determinística, notificações internas e e-mail resumido | Implementado; homologação manual pendente |
| PROMPT 028 | Oportunidades comerciais e Kanban integrado ao PNCP, monitoramento e simulador | Implementado; homologação manual do desenvolvedor pendente |
| PROMPT 029 | Documentos privados, versões, checklists e alertas de vencimento | Implementado; arquivos permanecem `NOT_SCANNED` sem antivírus ativo |
| PROMPT 030 | Propostas comerciais, composição financeira e exportação PDF | Implementado; envio a sistemas governamentais não é realizado |
| PROMPT 031 | Contratos administrativos, execução física/financeira, aditivos, obrigações e alertas | Implementado |
| PROMPT 032 | Agenda, tarefas pessoais e empresariais, recorrência limitada, integração de prazos e lembretes | Implementado; integrações externas de calendário permanecem fora do escopo |
| Fases posteriores | Dashboard gerencial, relatórios e auditoria | Planejado |
| Antes da operação empresarial | Acompanhamento do suporte Spring e das dependências, revisão do risco residual npm, pipeline GitHub Actions, segurança, operações e recuperação de dados | Planejado |
| Dívida técnica de interface | Reduzir os cinco estilos por componente acima do orçamento individual de 4 kB (Procurement 4,55; Monitoring 4,95; Opportunities 7,97; Agenda 6,78; Documents 5,57 kB), sem alterar limites nem mover CSS globalmente | Em aberto; bundle inicial permanece abaixo de 500 kB |

O início de cada fase depende da aprovação do desenvolvedor.
