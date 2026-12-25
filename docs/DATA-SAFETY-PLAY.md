# Ficha Data Safety do Google Play — Pulsa

> **Por que este documento existe mesmo sem publicação na Play.** O pacote `com.pulsa.player`
> **já pertence a outro desenvolvedor** na Google Play (listagem "Pulsa Player", do Amzilab,
> congelada em 7 de maio de 2026), e o Play exige um `applicationId` exclusivo por conta — ou
> seja, **este app não pode ser publicado na Play com o pacote atual**. A distribuição oficial
> é pelo site: **https://cleberleonheart-maker.github.io/pulsaweb/Pulsa.apk** (e pela release do
> GitHub). A ficha abaixo continua valendo como **documento de referência dos dados tratados**
> (e como formulário pronto caso o `applicationId` mude um dia). A política de privacidade
> pública e a que vai no app já estão no ar e em dia:
> https://cleberleonheart-maker.github.io/pulsaweb/privacidade.html

**Aplicativo:** Pulsa  
**Pacote:** `com.pulsa.player`  
**Versão analisada:** 5.12.61 (versionCode 258)  
**Data da análise:** 11 de dezembro de 2026  
**Contato de privacidade:** cleberleonheart@gmail.com

Esta ficha reúne as respostas tecnicamente defensáveis para o formulário **Data safety** do Google Play. Ela deve ser conferida novamente contra o APK publicado antes de cada atualização relevante do aplicativo.

## 1. Respostas principais

| Pergunta | Resposta | Justificativa |
|---|---|---|
| O app coleta ou compartilha dados dos tipos obrigatórios? | **Sim** | Há dados de identificação, atividade no app, dados de áudio e identificadores do dispositivo tratados quando conta, sincronização, controle remoto, IA ou reconhecimento são usados. |
| A coleta é obrigatória? | **Não, em parte** | A **telemetria é desligável** (Configurações → Conta → “Enviar diagnóstico ao servidor”: desligado, nenhum evento sai do aparelho). Synchronização, controle remoto, IA, transcrição, AudD, Last.fm e outros recursos dependem de uso ou configuração. A declaração final precisa distinguir “opcional” por recurso no formulário do Google. |
| Os dados são compartilhados com terceiros? | **Sim, de forma opcional** | Google (Cast, Android Auto, Gemini, Play Services), AudD, Last.fm, Apple/iTunes, Deezer, Internet Archive, Radio Browser, MusicBrainz, LRCLIB, Podcast Index e PeerTube recebem dados conforme o recurso ativado. Retenção e canal de exclusão de cada um conferidos em `docs/TERCEIROS-PRIVACIDADE.md` |
| Os dados são vendidos? | **Não** | Não há venda de dados nem publicidade baseada em rastreamento. |
| Dados são usados para publicidade ou marketing? | **Não** | O aplicativo não exibe anúncios nem cria perfis publicitários. |
| Todos os dados são criptografados em trânsito? | **Parcialmente** | O servidor público e as integrações externas usam HTTPS por padrão. O texto claro só é liberado para os hosts LAN/loopback conhecidos (`192.168.100.7` e `127.0.0.1`) e para as estações de rádio padrão que só oferecem stream em HTTP (`cast4.audiostream.com.br`, `centova17.ciclanohost.com.br`, `antena1.newradio.it`, `54.38.43.201`), via `res/xml/network_security_config.xml`; outros endereços em claro são bloqueados pelo sistema. A conexão de rádio é só de recebimento (áudio público); nenhum dado pessoal é enviado. O modo LAN, TVs e DLNA ainda podem usar HTTP nesses hosts — nesses casos, dados e token trafegam sem criptografia na rede local. |
| A pessoa pode solicitar exclusão? | **Sim** | Exclusão local pelo app/sistema e pedido de exclusão dos dados do servidor por e-mail. |
| O app é direcionado a crianças? | **Não** | Público geral. Existe modo família opcional, mas o app não é marketed como aplicativo infantil. |
| O app é elegível para o programa Familiares no Google Play? | **Não se aplica** | O app oferece controle parental local, mas não deve ser declarado como app infantil sem revisão específica do programa e dos requisitos de cada faixa etária. |

## 2. Dados coletados ou compartilhados

Marque apenas os tipos realmente usados pelo build publicado. As linhas “não” são respostas sugeridas para não declarar coleta sem evidência no código.

### Identificação pessoal

| Tipo | Coletado | Compartilhado | Finalidade | Opcional |
|---|---:|---:|---|---:|
| E-mail | Sim | Sim | Criar e identificar a conta, verificar login e diagnosticar o login | Não para quem cria conta; login Google é opcional |
| Telefone | Sim | Sim | Criar e identificar a conta quando usado como identificador | Não para quem cria conta |
| ID do usuário | Sim | Sim | Identificar a conta e autenticar as chamadas ao servidor | Necessário para o serviço de conta |
| Endereço | Não | Não | — | — |
| Nome | Não como identidade civil | Não | O app usa o identificador escolhido e o nome associado ao e-mail em confirmações | — |
| Data de nascimento | Não | Não | — | — |
| Gênero | Não | Não | — | — |
| Endereço físico | Não | Não | — | — |
| Nacionalidade | Não | Não | — | — |
| Estado civil | Não | Não | — | — |
| Info de orientação sexual | Não | Não | — | — |
| Info étnica | Não | Não | — | — |
| Info religiosa | Não | Não | — | — |
| Other IDs | Sim | Sim | UUID da conta e UUID anônimo do aparelho | Não |

Evidências: `core/Account.kt:8-113`, `core/Settings.kt:178-184`, `sync/AccountRegister.kt:14-42`, `sync/Net.kt:16-24`.

### Info financeira

| Tipo | Coletado | Compartilhado | Finalidade |
|---|---:|---:|---|
| Info de pagamento | Não | Não | — |
| Info de compra | Não | Não | — |
| Info de crédito | Não | Não | — |

### Saúde e fitness

| Tipo | Coletado | Compartilhado | Finalidade |
|---|---:|---:|---|
| Info de saúde | Não | Não | — |
| Info de fitness | Não | Não | — |

O app não usa sensores de saúde, fitness, localização ou biometricos para inferir estado do usuário.

### Mensagens

| Tipo | Coletado | Compartilhado | Finalidade |
|---|---:|---:|---|
| SMS/MMS | Não | Não | — |
| Info de outros apps | Não | Não | — |

### Ações no app

| Tipo | Coletado | Compartilhado | Finalidade | Opcional |
|---|---:|---:|---|---:|
| Interações no app | Sim | Sim | Reprodução, histórico, comandos e personalização da DJ | Parte das funções depende de sincronização |
| Info de uso do app | Sim | Sim | Diagnóstico, telemetria e lista de reprodução | Telemetria **desligável** (interruptor em Configurações → Conta); espelho depende da sincronização |
| Info de performance do app | Sim | Não com terceiros | Logs e diagnóstico de erros | Não |
| Info de navegação no app | Sim | Sim | Resultados de busca e consultas de podcasts, rádios e letras | Sim, por ação do usuário |
| Info de conta | Sim | Sim | Criação, autenticação e gerenciamento da conta | Não para quem cria conta |

Evidências: `sync/Telemetry.kt:12-44`, `sync/RemoteSync.kt:194-267`, `core/CrashLogger.kt:28-36`.

### Áudio

| Tipo | Coletado | Compartilhado | Finalidade | Opcional |
|---|---:|---:|---|---:|
| Voz ou áudio do usuário | Sim | Sim | Comandos de voz, identificação da música e transcrição de podcasts | Sim |

O reconhecimento da música envia até seis segundos de áudio ao AudD. A transcrição de podcast pode enviar o áudio ou a transcrição ao Gemini quando o usuário configura uma chave e ativa o recurso.

**Palavra de ativação personalizada (opt-in, só no aparelho):** quando o usuário grava a própria palavra (Configurações → DJ) e liga o interruptor, o app guarda apenas o **envelope de energia** da palavra (RMS em janelas de 50 ms, normalizado 0..1) — nunca a gravação de voz — e compara o microfone ao vivo contra esse desenho **localmente**. Nada da palavra é enviado ao servidor ou a terceiros; "Apagar" remove o envelope das preferências. O microfone só fica aberto com o interruptor ligado, a palavra gravada e música tocando (o mesmo serviço das mãos-livres), e o sistema mostra o indicador de gravação enquanto isso.

Evidências: `dj/DjRecognizer.kt:23-166`, `dj/DjCommandListener.kt:61-63,294-312`, `podcast/PodcastTranscribe.kt:260-536`, `dj/HotwordSample.kt`, `dj/HotwordRecorder.kt`, `dj/HotwordWordListener.kt`, `dj/HotwordService.kt`.

### Fotos e vídeos

| Tipo | Coletado | Compartilhado | Finalidade |
|---|---:|---:|---|
| Fotos | Não | Não | O app permite escolher uma foto local para o perfil, mas ela não é enviada pelo Pulsa. |
| Vídeos | Não como coleta do app | Não | O app reproduz e organiza vídeos locais; o cache de mídia não deve ser declarado como coleta. |

### Arquivos e documentos

| Tipo | Coletado | Compartilhado | Finalidade | Opcional |
|---|---:|---:|---|---:|
| Fotos e vídeos do usuário | Não como coleta | Não | Ver seção anterior |
| Arquivos ou documentos do usuário | Sim | Sim | Caminhos de mídia, playlists, favoritas e marcadores na sincronização/nuvem | Sim |

### Mensagens e dados de navegação

| Tipo | Coletado | Compartilhado | Finalidade |
|---|---:|---:|---|
| Info de navegação na web | Não | Não | — |
| Info de sessão | Sim | Sim | Estado do player, fila, códigos e controle remoto | Opcional |

### Dados de app

| Tipo | Coletado | Compartilhado | Finalidade |
|---|---:|---:|---|
| Conteúdo gerado pelo usuário | Sim | Sim | Playlists, favoritas, marcadores, perfil e correções de nomes |
| Other user content | Sim | Sim | Aprendizado da DJ, histórico e transcrições quando sincronizados |
| Info do app | Sim | Sim | Eventos de diagnóstico e versão |
| Other app diagnostics | Sim | Não com terceiros | Logs locais e identificação de erros |

### Identificadores do dispositivo

| Tipo | Coletado | Compartilhado | Finalidade | Opcional |
|---|---:|---:|---|---:|
| ID do dispositivo | Sim | Sim | Distinguir dispositivos e autenticar chamadas | Não |
| ID do usuário | Sim | Sim | Identificar a conta | Necessário para o serviço de conta |
| ID de publicidade | Não | Não | Não há publicidade nem rastreamento de anúncios |
| Outro ID | Sim | Sim | Código de sessão “ouvir juntos”, handoff e controle remoto | Sim |

O SDK do Google Cast mantém um identificador de instalação próprio, usado na busca de dispositivos e na sessão de projeção. Ele é tratado pelo Google como identificador do aplicativo e só existe quando o recurso de projetar é usado.

## 3. Finalidades e optionalidade por serviço

| Serviço | Dados principais | Finalidade | Compartilhado | Ativação |
|---|---|---|---|---|
| Conta e login | E-mail/telefone, IDs | Criar e autenticar a conta | Servidor do Pulsa; Google no login Google | Obrigatória para usar a conta |
| Telemetria | Eventos, IDs, versão | Diagnóstico | Servidor do Pulsa | **Opcional e desligável**: interruptor em Configurações → Conta (`core/Settings.kt:1081-1085`, `sync/Telemetry.kt:16-21`) |
| Controle remoto e ouvir juntos | Estado, fila, capa, códigos | Controlar e compartilhar | Servidor do Pulsa | Opcional |
| Espelho da biblioteca | Metadados das faixas | Player web | Servidor do Pulsa | Opcional |
| Nuvem | Playlists, favoritas, caminhos, progresso | Restaurar estado | Servidor do Pulsa | Opcional |
| Gemini | Títulos, artistas, áudio/transcrição | Sugestões e IA | Google | Opcional, exige chave |
| Google Cast e Android Auto | Título, artista, álbum, capa e endereço da mídia; busca de dispositivos cercanos | Projeter para TVs e usar o app no carro | Google (serviço do Cast) e o aparelho receptor na rede local | Opcional, por ação do usuário |
| AudD | Clipe de seis segundos | Identificar música | AudD | Opcional, exige token |
| Last.fm | Artista, faixa, álbum, horário | Scrobble | Last.fm | Opcional, exige chave |
| Busca de podcasts, rádios e letras | Termos de busca e metadados | Encontrar conteúdo | Apple, Radio Browser, Podcast Index, PeerTube e outros | Ação do usuário |

## 4. Criptografia em trânsito

A resposta conservadora para o Play Console continua sendo **“Não”** (ou “Parcialmente”), por causa dos caminhos HTTP na rede local.

- **HTTPS por padrão:** servidor público padrão, Google, AudD, Last.fm, Apple, Podcast Index, Radio Browser e demais integrações cloud. O download de atualizações (`util/UpdateChecker.kt`) não aceita mais hosts em claro — apenas HTTPS.
- **Texto claro restrito:** só é permitido para os hosts LAN/loopback conhecidos (`192.168.100.7` e `127.0.0.1`) e para as estações de rádio padrão que só oferecem stream em HTTP (`cast4.audiostream.com.br`, `centova17.ciclanohost.com.br`, `antena1.newradio.it`, `54.38.43.201`), declarados em `res/xml/network_security_config.xml`, removendo o `usesCleartextTraffic="true"` global do manifesto. A conexão de rádio é só de recebimento (áudio público); nenhum dado pessoal é enviado. Outros endereços `http://` (incluindo servidores custom digitados pelo usuário) são bloqueados pelo sistema.
- **HTTP local restante:** modo LAN e servidor em `127.0.0.1` nos hosts acima, comunicação com TVs/DLNA e o servidor temporário que o app abre para entregar a mídia ao aparelho Cast.

A política deve explicar essa diferença. Só responda “Sim” depois de garantir que TV, DLNA e sincronização local usem TLS.

## 5. Retenção e exclusão

| Local | Retenção | Exclusão |
|---|---|---|
| App | Enquanto os dados forem mantidos no dispositivo; logs locais têm teto de tamanho | Limpeza do app, apagar dados do app, desinstalar ou remover o backup manual |
| Servidor do Pulsa | Enquanto necessários à conta, sincronização, player web ou diagnóstico | Pedido para `cleberleonheart@gmail.com` |
| Gemini | conforme a política e as configurações da conta Google do usuário | nas configurações da conta Google e no app |
| AudD / Last.fm | conforme as políticas e configurações desses serviços | nas respectivas contas e no app |

A política pública deve informar o e-mail de exclusão e explicar a verificação de identidade. Não há endpoint no aplicativo para exclusão automática no servidor.

## 6. Backup do Android

O app declara `allowBackup="true"`, mas exclui as preferências compartilhadas. Bancos de dados, DataStore, arquivos de downloads e transcrições podem ser incluídos no backup ou na transferência de dados do Android.

Referências:

- `app/src/main/AndroidManifest.xml`
- `app/src/main/res/xml/backup_rules.xml`
- `app/src/main/res/xml/data_extraction_rules.xml`

## 7. Crianças e famílias

- Público-alvo geral; não declarar o app como infantil.
- Modo família opcional com senha, limite de volume, filtro por conteúdo e bloqueio de rádio/streaming.
- O responsável deve configurar e supervisionar o modo.
- Se houver controle parental remoto ou integração futura com Google Families, revisar esta ficha antes da publicação.

## 8. Checklist antes de enviar ao Play Console

- [x] Conferir a versão publicada e o código `versionCode` (5.12.59 / 256).
- [x] Confirmar no APK quais permissões e serviços estão realmente ativos.
- [x] Atualizar a página pública de privacidade para coincidir com `res/raw/privacidade.html` (publicada em 08/12/2026, texto conferido byte a byte com o do APK).
- [x] Declarar Google Cast e Android Auto na política e na ficha (o `play-services-cast-framework` e o descritor do Android Auto estão no APK).
- [x] Tornar a telemetria opcional e desligável (5.12.59).
- [x] Garantir que `cleberleonheart@gmail.com` esteja publicado e responda aos pedidos de exclusão (confirmado pelo desenvolvedor em 08/12/2026). O endereço está no app (**Configurações → Conta → Privacidade**), na página pública de política, nas notas de release do GitHub e no menu Perfil da PWA.
- [ ] Testar a exclusão de conta e os dados sincronizados no servidor.
- [x] Rever se a telemetria básica pode ser marcada como opcional — **sim, desde 5.12.59 (256)**: há interruptor “Enviar diagnóstico ao servidor” em Configurações → Conta; desligado, nenhum evento de diagnóstico é enviado ao servidor (os logs locais continuam no aparelho).
- [ ] Reavaliar “criptografia em trânsito: não”: os fallbacks HTTP fixos do `UpdateChecker` foram removidos e o `usesCleartextTraffic="true"` global saiu do manifesto (cleartext em `192.168.100.7`, `127.0.0.1` e nas estações de rádio padrão só-HTTP, via `network_security_config`). Ainda faltam TLS em TV/DLNA/sincronização local para marcar “Sim”.
- [x] Conferir a política de cada terceiro relativamente a retenção, exclusão e acesso no Brasil — **auditoria feita em 09/12/2026** (tabela completa em `docs/TERCEIROS-PRIVACIDADE.md`): risco **alto** para AudD, Gemini na cota gratuita e LRCLIB; **médio** para Radio Browser, Internet Archive e Podcast Index; **baixo** para os demais. A política do app passou a declarar a retenção de cada serviço e a avisar que apagar no Pulsa não apaga nos terceiros.
- [ ] Revalidar as respostas após alterações em Gemini, AudD, Last.fm, Podcast Index, sincronização, Cast ou DLNA.

## 9. Endereço público da política

A URL para colar no Play Console (Data safety → Política de Privacidade e ficha da loja):

**https://cleberleonheart-maker.github.io/pulsaweb/privacidade.html**

O arquivo é servido pelo repositório `cleberleonheart-maker/pulsaweb` (GitHub Pages) e o
texto é o mesmo que o app mostra em **Configurações → Conta → Privacidade**. Quando a
política mudar no app, o mesmo arquivo precisa ser atualizado no site antes de publicar
uma nova versão.
