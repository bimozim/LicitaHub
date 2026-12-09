# Roadmap e estado do projeto

O LicitaHub é um projeto de portfólio, sem monetização. Este roteiro descreve o código atual e as pendências de validação; “implementado” não significa homologado para produção.

| Área | Estado atual | Limite ou próximo passo |
|---|---|---|
| Monólito modular, autenticação e sessões | Implementados | Fluxos locais cobertos por testes; publicação ainda depende de hardening e implantação controlada. |
| Workspaces, empresas, equipes e RBAC | Implementados | Autorização é validada no backend. |
| PNCP e monitoramento | Catálogo persistido, sincronização assíncrona paginada e compatibilidade determinística implementados | Disponibilidade/consulta externa varia; não há envio de propostas ao PNCP. |
| Simulador, oportunidades e Kanban | Implementados | Simulações e etapas comerciais permanecem separadas dos registros oficiais. |
| Documentos e habilitação | Implementados com armazenamento privado, versões e checklists | `NOT_SCANNED` não é considerado limpo; downloads em produção são fail-closed. Scanner final ARM64 ainda requer homologação. |
| Propostas e contratos | Implementados | Exportação/registro são internos; não há protocolo ou operação governamental. |
| Agenda e tarefas | Implementadas | Datas de origem permanecem autoritativas; calendários externos não estão integrados. |
| Dashboard e relatórios | Implementados | Métricas seguem permissões financeiras e distinção real/simulado. |
| Infraestrutura OCI/CI/CD | Arquivos de preparação existem; nenhum recurso cloud foi provisionado | ARM64 nativo, HTTPS, backups externos e restauração ainda não homologados. Nenhuma publicação pública está autorizada. |

## Pendências de segurança e validação

| Referência | Estado | Ação ainda necessária |
|---|---|---|
| R-01 | Parcial | Reavaliar `tar@7.5.24` na árvore de desenvolvimento quando houver atualização Angular CLI/`pacote` compatível; auditoria de produção `npm audit --omit=dev` reportou zero. |
| R-02 | Parcial | Triar findings atuais PostgreSQL/ClamAV e estágio de build Node; homologar scanner, imagens e execução ARM64 antes de hospedagem pública. |
| R-03 | Encerrado nesta auditoria | 178 componentes Maven consultados na OSV, sem correspondências de vulnerabilidade. Reauditar na evolução de dependências. |
| R-04 | Aberto conforme registro do proprietário; definição detalhada não localizada nos documentos versionados | Não reclassificar nem inventar escopo. Recuperar a descrição original do achado antes de tratá-lo. |

R-04 não foi encontrado por identificador no README, roadmap ou documentação versionada durante a revisão; sua pendência é preservada sem atribuir uma descrição presumida.

Outras pendências para uma eventual hospedagem pública: configurar e validar HTTPS/HSTS/CSP na borda, executar restauração de backup externo em ambiente descartável, homologar performance HTTP em infraestrutura representativa e concluir rotação de credenciais previamente expostas antes de qualquer uso público. Isso não impede publicar o código-fonte no GitHub, sujeito à revisão de segredos e aos gates de CI.

## Qualidade visual e scripts operacionais

- R-11: o build atual tem 7 avisos de orçamento por componente (limite individual 4 kB). Nenhum limite foi ampliado; a redução segura permanece pendente.
- R-12: ShellCheck 0.12.0 passou nos 11 scripts shell versionados após correções estáticas pequenas; os 31 cenários operacionais simulados passaram.

O início de qualquer provisionamento ou publicação depende de autorização explícita do proprietário.
