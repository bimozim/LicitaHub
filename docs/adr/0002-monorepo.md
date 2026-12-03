# ADR 0002 — Monorepo

**Estado:** aceito na Fase 01.

Um repositório reúne o servidor, o cliente, o Compose e a documentação. Uma revisão pode avaliar mudanças coordenadas no DTO, no cliente e nos testes. Maven e npm mantêm ciclos de build independentes. Repositórios separados acrescentariam coordenação de versões e de documentação com pouca vantagem para esta etapa. A segmentação de pipelines por diretório será avaliada na etapa de GitHub Actions.
