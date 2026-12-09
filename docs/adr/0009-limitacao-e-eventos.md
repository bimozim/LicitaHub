# ADR 0009 — Limitação de abuso e eventos de segurança

**Estado:** aceito para a Fase 02.

O cadastro e o login públicos precisam limitar abuso, preservar o custo do Argon2 e evitar que a resposta divulgue a existência da conta. Contadores atômicos em PostgreSQL foram escolhidos para compartilhar o limite sem incluir Redis ou coordenar mapas locais. Uma janela fixa permite rajadas na fronteira do minuto. A origem lida do socket previne confiança em cabeçalhos arbitrários e exige calibração quando há proxy único.

Registros de eventos mantêm tipo, IDs técnicos, hora e correlação, sem senhas ou valores de tokens. Eventos de conclusão e revogação são gravados na transação do caso de uso. Definição de retenção e expurgo para eventos e dados históricos segue como condição de publicação. Limites e equivalência das respostas são testados por integração. Medição de latência e carga do ambiente-alvo permanece pendente. [OWASP ASVS](https://owasp.org/projects/ASVS)
