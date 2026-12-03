# ADR 0003 — PostgreSQL 17 e Flyway

**Estado:** aceito na Fase 01.

O PostgreSQL 17 atende à stack e permite validar o mesmo dialeto no desenvolvimento e na integração. O Flyway cria o esquema `licitahub` configurado e registra as migrações em seu histórico. A V1 adiciona um comentário de propriedade técnica ao esquema, tornando explícito que sua evolução é responsabilidade do Flyway. Isso estabelece uma primeira operação versionada e preserva a ausência de tabelas de domínio. A tabela de histórico é criada pelo próprio Flyway.

Liquibase seria outra opção de versionamento. Para esta base, SQL versionado permite ler diretamente as alterações PostgreSQL. O DDL automático do Hibernate dificultaria o controle do histórico e das mudanças entre ambientes. O modo `validate` verifica o mapeamento quando houver entidades e o Flyway valida os checksums desde a primeira migração. Divergências interrompem a inicialização. Produção exigirá definir a estratégia de privilégios para migração e aplicação.

Na consolidação, o Flyway passou a ser gerenciado pelo Spring Boot 4.2. A V1 é preservada e validada também sobre o histórico criado pelo Boot 3.5. O health check do Compose usa TCP local para verificar o listener final. [ADR da migração Spring](0004-spring-boot-4-2.md)
