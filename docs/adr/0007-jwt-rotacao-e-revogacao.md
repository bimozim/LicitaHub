# ADR 0007 — JWT e revogação de sessões

**Estado:** aceito para a Fase 02.

Adotamos JWT de 15 minutos assinado com RSA e verificado por Spring Security e Nimbus JOSE. Chaves públicas permitem verificar sem compartilhar o material de assinatura. O prazo limita o uso de um token já emitido. A sessão com refresh opaco tem teto absoluto de sete dias para equilibrar reautenticação e exposição.

Consideramos sessão totalmente stateful, consulta da sessão em todas as chamadas e rotação com tolerância a reenvio. A validação JWT local e a consulta de sessão para operações sensíveis tornam explícitos os efeitos da revogação. O PostgreSQL guarda hashes e relação token–família. A reutilização encerra a família e a transação confirma essa decisão antes do erro HTTP. Uma janela de reenvio aumentaria a complexidade e poderia aceitar replay de um token furtado. Web Locks reduz corridas entre abas onde disponível. A perda da resposta de refresh pode exigir login novo. O teste concorrente exige um único sucessor e revogação persistida.

[Modelo, fluxos e chaves](../12-autenticacao-e-seguranca.md) · [RFC 9700](https://www.rfc-editor.org/rfc/rfc9700.html#section-4.14)
