# ADR 0001 — Monólito modular

**Estado:** aceito na Fase 01.

Uma aplicação Spring Boot será organizada por capacidades de negócio, com entrada HTTP, regras e persistência sob a responsabilidade de cada domínio conforme a necessidade. A fundação tem um único processo e um pequeno pacote de diagnóstico. Os módulos de negócio surgirão quando houver casos de uso aprovados.

Microsserviços acrescentariam contratos distribuídos, observabilidade interprocessos, infraestrutura e tratamento de falhas parciais cedo demais. Uma organização global por camada reduziria a visibilidade das fronteiras de domínio. O monólito modular simplifica o deploy e permite refatorar limites enquanto o produto amadurece. As fronteiras exigirão revisão e testes de dependência quando existirem módulos reais.
