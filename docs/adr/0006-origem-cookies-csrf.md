# ADR 0006 — Mesma origem, cookies e CSRF

**Estado:** aceito para a Fase 02.

O navegador precisa renovar uma sessão sem expor seu segredo à aplicação JavaScript. Consideramos enviar refresh no corpo e hospedar a API em outra origem. A primeira alternativa exigiria disponibilizar o segredo à SPA. A segunda exigiria política adicional de CORS e cookies entre origens.

Angular e Spring compartilham a origem pública. O JWT permanece em memória e o refresh utiliza cookie host-only, HttpOnly, Secure em produção, SameSite Lax e escopo `/api/v1/auth`. O Spring implementa CSRF de SPA com cookie separado e o Angular envia o cabeçalho correspondente. A origem de mutações é verificada quando presente. A CSP limita scripts à própria origem. O Material requer estilos inline. O teste Spring verifica origem, CSRF e atributos em produção. O teste em Chrome verifica os fluxos reais via proxy. A implantação ainda precisa validar os cabeçalhos no servidor estático.

[Spring Security CSRF](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html) · [Segurança do Angular](https://angular.dev/best-practices/security)
