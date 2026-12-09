# Visão do produto

O LicitaHub é um projeto de portfólio para apoiar pessoas e empresas brasileiras na descoberta e organização de oportunidades de contratação pública. A integração com o PNCP fornece consulta de dados públicos quando o serviço está disponível. A aplicação complementa os portais oficiais: somente os órgãos e canais oficiais podem confirmar atos e participação em uma contratação.

## Problema e proposta

Informações de contratações, documentos, prazos e atividades comerciais ficam distribuídas por diferentes fontes e processos. O LicitaHub reúne ferramentas de consulta, análise e organização em um monólito modular, preservando a separação entre catálogo público, simulações e dados privados de cada workspace.

## Escopo entregue

O código contém autenticação, gestão empresarial e pessoal, catálogo PNCP, monitoramento determinístico, simulações, oportunidades/Kanban, documentos e checklists, propostas, contratos, agenda/tarefas, dashboard e relatórios. Registros simulados são identificados e não são tratados como fatos oficiais ou indicadores comerciais reais.

O projeto não transmite propostas ao governo, não emite certidões e não atesta habilitação jurídica. A sincronização externa pode ficar indisponível sem impedir a consulta ao catálogo local persistido.

## Estado de validação

O desenvolvimento e testes locais estão disponíveis. A preparação cloud não foi provisionada e a aplicação não está homologada para hospedagem pública. Permanecem riscos de dependências e imagens, homologação ARM64/ClamAV, HTTPS e recuperação externa de backups, descritos no [roadmap](08-roadmap.md) e no [guia de infraestrutura](../deploy/README.md).
