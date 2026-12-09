# Terceiros do Pulsa — retenção, exclusão e Brasil

**Data da auditoria:** 9 de dezembro de 2026  
**Escopo:** os serviços externos que o Pulsa usa — retenção de dados, canal de exclusão para o titular e situação no Brasil (LGPD).  
**Por que existe:** a ficha de dados do app precisa declarar o que cada terceiro faz com o que recebe. Sem essa conferência, a política do app afirmava coisas que ninguém tinha verificado.

## Resumo do risco

| Nível | Terceiros | Por quê |
|---|---|---|
| **Alto** | AudD, Google Gemini (cota gratuita), LRCLIB | Retenção indeterminada ou uso secundário dos dados; LRCLIB publica termos de busca agregados |
| **Médio** | Radio Browser, Internet Archive, Podcast Index | Sem política publicada, política antiga, ou logs por prazo fixo |
| **Baixo** | Last.fm, Google Play Services, Apple/iTunes, Deezer, MusicBrainz | Prazos declarados e canal de exclusão para o titular |

## Tabela por serviço

| Serviço | O que recebe | Política | Retenção | Exclusão do titular | Brasil / LGPD |
|---|---|---|---|---|---|
| **AudD** | até 6 s de áudio do microfone | https://audd.io/privacy/ · https://audd.io/terms/ | "Enquanto você não pedir para deletar" (sem prazo). O áudio processado não é retido quando é inútil ao reconhecimento, mas links de arquivo e *fingerprints* podem ser guardados. Os ToS permitem uso desidentificado/agregado do conteúdo do cliente para melhorar o serviço | `privacy@audd.io`. Os ToS deixam a responsabilidade de consentimento/licença do áudio com o app | **Não menciona LGPD**; direitos só para residentes europeus (GDPR). Transferências para EUA/Reino Unido |
| **Google Gemini** | títulos/artistas, áudio ou transcrição | https://ai.google.dev/gemini-api/terms · https://developers.google.com/terms/api-services-user-data-policy | **Cota gratuita:** prompts/áudio e respostas usados para melhorar produtos, com **revisão humana** e dados desacoplados da conta. **Cota paga:** prompts e respostas **não** são usados para melhorar produtos; logs por "período limitado" só para segurança. Grounding with Search: 30 dias | Exclusão/portabilidade pela conta Google (Takeout) e pela central do Gemini (histórico de 18 meses por padrão, revisado por humano até 3 anos); logs de segurança não são excluíveis pelo desenvolvedor | **Sim** — https://policies.google.com/privacy tem seção "Brazilian requirements" (ANPD), controlador Google LLC no Brasil |
| **LRCLIB** | artista e faixa, e o termo digitado | https://lrclib.net/privacy | Termos de busca guardados de forma **agregada**, sem identidade e sem IP, e **podem ser exibidos publicamente** em listas de buscas frequentes. Logs do servidor "só pelo tempo necessário". Hash de IP+e-mail: 24 h; sessões: 30 dias | Pedidos pelo repositório no GitHub; o desenvolvedor pode apagar aplicações e encerrar sessões | Não cita LGPD; direitos "conforme onde você mora" |
| **Radio Browser** | o termo digitado na busca | **não existe política publicada** | Access log com IP, user-agent, referer e path, rotacionado (~10 dias). Cliques de estação gravam `stationuuid/clickuuid/timestamp` sem IP | **Nenhum canal** — não há política nem contato de privacidade | Sem informação |
| **Internet Archive** | consulta de item | https://archive.org/about/terms.php (a Privacy Policy embutida é de 10/03/2001) | **Não informa prazo**: logs de servidor (domínio, IP, página, hora), cookies, e-mails de quem se comunica | `info@archive.org` para ver, atualizar ou deletar dados | Não menciona LGPD; lei aplicável: Califórnia |
| **Podcast Index** | termo de busca + token configurado | https://raw.githubusercontent.com/Podcastindex-org/legal/main/PrivacyPolicy.md (v1.0, 28/04/2022) · https://api.podcastindex.org/tos_v2.0.html | Logs de servidor **apagados após 90 dias** (IP, app, idioma, data/hora, query params, geolocalização via Cloudflare). E-mails de RSS não são retidos | Exclusão total e irrecuperável de contas a pedido (`delete@podcastindex.org`) | Não cita LGPD/ANPD |
| **Last.fm** | artista, faixa, álbum, horário | https://www.last.fm/legal/privacy · https://www.last.fm/api/tos | "Prazo razoavelmente necessário"; dados de registro enquanto a conta existir; logs técnicos (IP, device IDs, cookies) | Acesso, correção, exclusão de conta e dados (`dp3@last.fm`); resposta em 1 mês (até 3) | Não cita LGPD, mas o canal global de direitos atende |
| **Google Play Services / voz** | e-mail da conta ou comandos de voz | https://policies.google.com/privacy · https://play.google.com/intl/en-US_us/about/play-terms/index.html | Dados de conta até a exclusão da conta; demais dados deletados ou anonimizados depois do prazo definido; alguns mantidos por obrigação legal ou segurança | Exclusão da Conta Google (Takeout + delete), Google Play Console, Android Device Manager | **Sim** — seção "Brazilian requirements" (ANPD) |
| **Apple / iTunes** | termo de busca de podcast | https://www.apple.com/legal/privacy/en-ww/ · https://www.apple.com/legal/privacy/data/en/itunes-store/ · https://www.apple.com/legal/privacy/data/en/search/ | "Somente pelo tempo necessário". iTunes Store: compras/downloads retidos **≥10 anos** (30 na China); navegação e buscas por período mais curto | https://privacy.apple.com (acesso, correção, portabilidade, restrição, exclusão); Apple pode negar exclusão de transação por obrigação legal, com atraso em backups | Política global não menciona Brasil/LGPD; adere CBPR/PRP; direitos globais para todos |
| **Deezer** | faixa/álbum consultado | https://www.deezer.com/legal/personal-datas (pt-BR) · https://developers.deezer.com/termsofuse | Tabela de retenção: **3 anos** (identificadores, uso, conteúdo do usuário, histórico de pesquisa, diagnóstico), **10 anos** (informações financeiras), **+5 anos** de arquivo | Excluir conta e dados nas configurações ("Gerenciar conta → Excluir minha conta") ou pelo formulário de atendimento | Política em português com DPO e formulário no Brasil, mas **não cita LGPD/ANPD** nominalmente |
| **MusicBrainz / MetaBrainz** | artista, faixa, duração | https://metabrainz.org/privacy · https://metabrainz.org/gdpr | IP em web logs: **7 dias** com auto-delete; fora isso não guarda dados identificáveis além do perfil público | Exclusão de conta remove dados identificáveis e anonimiza os não identificáveis; exportação disponível | Não cita LGPD; cumpre GDPR e oferece o mesmo a todos (`gdpr@metabrainz.org`) |

## O que o app precisa ajustar

1. **Dizer na política o que a auditoria achou** — já está na seção 4 do texto do app: Gemini na cota gratuita usa as mensagens e o áudio para melhorar produtos (com revisão humana), o AudD guarda dados até pedido de exclusão e pode usar conteúdo desidentificado, o LRCLIB publica termos de busca agregados e o Radio Browser não tem política publicada.
2. **Avisar que apagar no Pulsa não apaga nos terceiros** — está na seção 8 do texto do app. Cada serviço tem prazo e canal próprios.
3. **Chave de API paga no Gemini** — é a mudança que zera o maior risco (uso dos prompts para treino). Quem usa cota gratuita precisa saber disso antes de mandar áudio de podcast.
4. **AudD: aviso antes do primeiro envio** — o áudio ambiente pode conter fala de terceiros, e a responsabilidade de consentimento fica com o app.
5. **LRCLIB: não transformar texto livre em query** — valida contra o catálogo local antes de consultar, e manda sempre "artista – faixa" completos.
6. **Radio Browser: identificar o app e cachear localmente** — `User-Agent` com nome e e-mail de contato, cache curto, e nenhum dado além do termo.
7. **Podcast Index: token do app, não do usuário final** — o app já exige chave do próprio usuário; vale manter esse desenho.
8. **Cache local com TTL curto (24–72 h)** para termos de busca e respostas, e um botão "limpar histórico" para o usuário.
9. **Trilha de auditoria local do que foi enviado a cada terceiro** — para responder a um pedido de acesso com verdade, sem inventar.

## Não confirmado

- Termos específicos de **Google Play Services**: o endereço de termos redireciona e não foi capturado; o Play ToS de 17/11/2026 cobre o serviço e remete à política do Google.
- **Apple/LGPD**: nenhuma menção a "Brazil"/"LGPD" na política global; a versão pt-BR do hub é JS-only e não pôde ser extraída.
- **Last.fm, Deezer, Podcast Index, Radio Browser, MetaBrainz**: nenhum cita LGPD/ANPD nominalmente; os direitos existem, mas o enquadramento jurídico brasileiro não é declarado.
- **Radio Browser**: a inexistência de política foi confirmada por varredura de código e repositórios, não por declaração do mantenedor.
- **LRCLIB**: política lida por inteiro, mas sem data de revisão visível.
- **Podcast Index**: a versão oficial publicada é a v1.0 de 28/04/2022; `podcastindex.org/privacy` responde 403.
- **Internet Archive**: o texto vigente vem da página de Termos (Privacy Policy de 10/03/2001), lido via snapshot de nov/2024.
- **Gemini (cota paga)**: prazo exato do "período limitado" de logging não publicado.
- **AudD**: prazo de retenção de "Client Information" indeterminado por desenho ("unless and until you ask us to delete").
