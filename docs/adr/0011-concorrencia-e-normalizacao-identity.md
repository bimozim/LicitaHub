# ADR 0011 — Concorrência da identidade e política de e-mail

**Estado:** aceito na consolidação da Fase 02.

## Contexto

O cookie de refresh é compartilhado pelo navegador. Cada aba tem sua própria memória JavaScript. O Web Lock anterior serializava parte das operações, mas uma aba podia entrar na fila com um contexto antigo e, ao progredir, usar o cookie de outra identidade. O relógio de chegada de respostas também é independente da ordem das transações no servidor. Um código 401 tardio com Set-Cookie podia apagar um cookie mais novo.

O limitador anterior consumia uma cota global antes de testar o limite da origem. O reenvio de e-mail invalidava um link ainda válido mesmo se a nova entrega falhasse. Normalizar todo o endereço para minúsculas alterava a parte local encaminhada ao SMTP.

## Decisões implementadas

- A SPA usa Web Locks para as operações de sessão e de credencial coordenadas. Um marcador aleatório compartilhado em localStorage distingue gerações ativas e bloqueadas. Ele não contém identificador de usuário, de sessão ou token. A leitura síncrona do marcador, dentro do lock e depois da resposta, é a barreira de consistência. O BroadcastChannel e o evento storage limpam a memória local e aceleram a atualização da interface. Um GET protegido antigo não é repetido sob outra sessão.
- Para login e logout, a SPA bloqueia a geração antes da chamada. Uma falha ambígua de refresh também bloqueia nova restauração automática. Login confirmado abre uma geração ativa nova. Um navegador sem Web Locks, Web Storage acessível ou contexto seguro não inicia login ou restauração pela SPA. A escolha privilegia a consistência entre abas. Testes Angular simulam espera e ordem adversa de respostas, e Chrome executa o fluxo com duas abas reais. [Web Locks](https://developer.mozilla.org/en-US/docs/Web/API/Web_Locks_API) · [BroadcastChannel](https://developer.mozilla.org/en-US/docs/Web/API/Broadcast_Channel_API)
- A API expõe o UUID da sessão no DTO de emissão. Na renovação de uma sessão já conhecida e no logout, o cabeçalho X-Session-ID vincula a expectativa da aba à sessão representada pelo cookie. O cabeçalho não concede acesso. O cookie continua sendo a credencial. A inicialização sem sessão conhecida pode usar o cookie compartilhado quando a geração permite. Refresh rejeitado e logout de contexto divergente não sobrescrevem cookies. Revogação explícita e mudanças de senha mantêm a revogação no banco e deixam o cookie expirar ou ser substituído em novo login.
- O limitador cobra primeiro origem e identificador. Em seguida, cobra a cota compartilhada da própria ação. Login tem limite compartilhado de 300/min, refresh de 600/min e as demais ações limitadas de 120/min cada. Atacar uma ação com múltiplas origens ainda pode esgotar sua cota. Janela fixa, limite no proxy e calibração permanecem temas operacionais.
- Até três desafios válidos podem coexistir por usuário e finalidade, com contagem sob a trava da conta. Reenvio mantém os anteriores ativos. O primeiro consumo bem-sucedido invalida os demais. O teto limita a emissão mesmo com requisições concorrentes, mas se três entregas falharem, pode ser necessário esperar o vencimento antes de emitir outra.
- A normalização aplica minúsculas somente ao domínio. A parte local mantém grafia, pontos e aliases. A chave única da V2 continua sendo o endereço resultante. Registros legados já gravados em minúsculas mantêm sua grafia armazenada. A grafia original perdida não pode ser reconstruída com segurança. Não haverá fallback silencioso por minúsculas nem fusão automática de contas. [RFC 5321, semântica da caixa postal](https://www.rfc-editor.org/rfc/rfc5321.html#section-2.3.11)

## Alternativas e limites

Uma fila JavaScript por aba deixa outras abas concorrentes. Depender apenas do BroadcastChannel permite que uma operação avance antes da entrega da mensagem. Um marcador sem trava identifica respostas antigas, mas não ordena envios que mudam o cookie. A combinação proposta preserva a rotação estrita no banco. Clientes que ignoram o protocolo de coordenação continuam sujeitos ao comportamento estrito do servidor. Uma nova aba pode restaurar a sessão atual do mesmo perfil de navegador. Abas existentes com uma geração antiga precisam autenticar-se novamente.

V1 e V2 permanecem intactas. A contagem, os estados e a revogação usam as tabelas e os índices existentes. A adoção de aliases de provedores, migração de grafia antiga e mudança de política de recuperação são decisões separadas.
