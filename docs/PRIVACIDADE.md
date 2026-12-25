# Política de Privacidade do Pulsa

**Status:** vigente a partir de 11 de dezembro de 2026  
**Versão do aplicativo coberta:** 5.12.61 (versionCode 258)  
**Contato:** cleberleonheart@gmail.com

Esta é a política de privacidade do Pulsa, aplicativo Android de reprodução e organização de mídia. A mesma versão é empacotada no aplicativo em `app/src/main/res/raw/privacidade.html` e pode ser aberta em **Configurações → Conta → Privacidade**.

## 1. Resumo

- A biblioteca, as playlists, o histórico e a maioria das preferências são mantidos localmente.
- O servidor do Pulsa recebe dados quando são usados conta, telemetria, controle remoto, “ouvir juntos”, espelho da biblioteca, aprendizado da DJ ou sincronização na nuvem.
- **A telemetria é opcional e desligável:** em Configurações → Conta, o interruptor “Enviar diagnóstico ao servidor” corta todo evento de diagnóstico. Os logs de erro continuam locais.
- IA, transcrição, identificação de músicas, Last.fm e outros recursos externos dependem de ativação e, quando necessário, de uma chave ou token do próprio usuário.
- O servidor público e as integrações externas usam HTTPS por padrão. O texto claro só é liberado para os hosts LAN/loopback conhecidos (`192.168.100.7` e `127.0.0.1`) e para as estações de rádio padrão que só oferecem stream em HTTP (`cast4.audiostream.com.br`, `centova17.ciclanohost.com.br`, `antena1.newradio.it`, `54.38.43.201`), via `res/xml/network_security_config.xml`; outros endereços em claro ficam bloqueados pelo sistema. A conexão de rádio é só de recebimento (áudio público); nenhum dado pessoal é enviado a esses servidores. O modo servidor local, TVs e DLNA ainda podem usar HTTP na rede local nesses hosts — nesses casos, os dados não são criptografados durante o trânsito. O mesmo vale para a projeção em TVs, que abre um servidor HTTP temporário na rede local.
- Não há venda de dados, publicidade baseada em rastreamento, acesso a contatos, SMS, agenda, localização ou histórico de chamadas.
- O pedido de exclusão dos dados do servidor pode ser enviado para `cleberleonheart@gmail.com`.

## 2. Responsável e contato

O desenvolvedor do Pulsa é responsável pelos dados tratados pelo aplicativo e pelo servidor de sincronização.

**E-mail de privacidade:** `cleberleonheart@gmail.com`

Ao solicitar a exclusão, informe o e-mail, telefone ou ID da conta, se souber. O identificador do aparelho também pode ajudar a localizar os dados, mas não é obrigatório.

## 3. Dados tratados

### 3.1 Dados locais

| Categoria | Dados | Finalidade | Evidência principal |
|---|---|---|---|
| Mídia | Referências a músicas, vídeos e podcasts, metadados e capas | Listar e reproduzir a biblioteca | `core/Permissions.kt:14-34`, `data/Library.kt` |
| Biblioteca e organização | Filas, playlists, favoritas, marcadores, histórico de streaming e correções de nomes | Organizar e retomar o conteúdo | `data/db/PulsaDatabase.kt:10-24`, `data/StreamHistory.kt:35-40` |
| Reprodução e DJ | Reproduções, pulos, tempo ouvido, avaliações, metas por dispositivo, memórias e preferências da DJ | Personalizar a seleção automática | `dj/DjLearn.kt:539-560`, `dj/DjMemory.kt:8-27` |
| Perfil e preferências | Apelido, status, foto, equalizador, perfis de som, efeitos, alarmes e configuração geral | Personalizar o aplicativo | `core/Profile.kt:11-46`, `core/Settings.kt` |
| Podcasts e vídeos | Transcrições, respostas, marcações de propaganda, progresso e transferências | Reproduzir e pesquisar conteúdo | `podcast/PodcastTranscribe.kt`, `podcast/AdSkip.kt` |
| Diagnóstico | Logs locais de erros e atividades | Diagnosticar falhas | `core/CrashLogger.kt:28-36,51,84` |
| Credenciais | Hashes de senha derivados com PBKDF2, tokens e chaves de integrações | Autenticar a pessoa e os serviços | `core/Account.kt:80-96,115-143`, `core/Settings.kt:327-360,437-476` |

O botão de limpeza remove o cache configurado. Limpar os dados do aplicativo ou desinstalá-lo remove os demais dados locais, respeitando as exceções do sistema operacional e do armazenamento externo.

### 3.2 Dados enviados ao servidor do Pulsa

| Recurso | Dados enviados | Destino e finalidade |
|---|---|---|
| Conta | Identificador escolhido, ID de usuário, UUID da conta e UUID do aparelho | `POST /register`; criar e manter a conta e autenticar as demais chamadas |
| Telemetria | Eventos de diagnóstico, identificadores técnicos, versão e, em alguns eventos, o título da faixa em reprodução | `POST /telem`; diagnosticar falhas e entender o uso básico. **Desligável** em Configurações → Conta (`core/Settings.kt:1081-1085` → `telemetry_enabled`, `sync/Telemetry.kt:16-21`) |
| Estado do player | Reprodução, posição, volume, faixa atual, fila e miniatura da capa | `POST /state`; controle remoto e player web |
| Biblioteca | ID, título, artista, álbum e duração das faixas | `POST /songs`; espelhar a biblioteca no servidor |
| Aprendizado da DJ | Reproduções, pulos, tempo ouvido e avaliações por faixa | `POST /djlearn`; sincronizar a personalização da DJ |
| Nuvem | Playlists, favoritas, caminhos de mídia, marcadores, progresso, “onde parei” e transferências | `POST /cloud`; restaurar o estado no mesmo aparelho/conta |
| Sessões | Código e dados da sessão “ouvir juntos”, handoff ou controle remoto | endpoints de sessão e comandos; compartilhar e controlar a reprodução |
| Segurança | Identificadores técnicos e dispositivos bloqueados | endpoint de bloqueio; proteger contas e sessões |

Evidências: `sync/AccountRegister.kt:14-42`, `sync/Telemetry.kt:12-44`, `sync/RemoteSync.kt:194-267,340-430`, `sync/MirrorSync.kt`, `sync/RemoteControl.kt`, `sync/Handoff.kt`, `core/Blacklist.kt:9-45`.

O e-mail usado no login Google pode aparecer em um evento de diagnóstico enviado ao servidor (`LoginActivity.kt:389`). A senha do Pulsa não é enviada: o aplicativo mantém localmente sal e hash derivado com PBKDF2-HMAC-SHA256 (`core/Account.kt:80-96,115-143`).

### 3.3 Recursos opcionais e terceiros

Os seguintes recursos dependem de ação explícita da pessoa e, quando aplicável, de uma chave ou token configurado por ela.

| Serviço | Dados enviados | Finalidade | Ativação |
|---|---|---|---|
| Google Gemini | Títulos e artistas; áudio ou transcrição de podcast; trechos de transcrição | Sugestões, transcrição, respostas e identificação de propaganda | Chave do Gemini e recurso ativado |
| Google Play Services / reconhecimento de voz | E-mail da conta ou comandos de voz | Login e reconhecimento de fala | Login Google ou modo de voz online |
| Google Cast e Android Auto | Título, artista, álbum, capa e endereço da mídia enviados ao aparelho receptor; busca de dispositivos cercanos pelo serviço do Google | Projeter para TVs e usar o app no carro | Ação do usuário (botão de projetar, conexão do carro) |
| AudD | Clipe de áudio de até seis segundos | Identificar a música em reprodução | Recurso de reconhecimento e token |
| Last.fm | Artista, faixa, álbum e horário | Scrobble | Chave e integração ativadas |
| Apple/iTunes | Termo de busca e metadados de podcast | Descobrir podcasts e capas | Consulta online |
| Deezer / Internet Archive | Faixa consultada | Identificação e download oficial | Ação do usuário |
| Radio Browser | Termo de busca | Descobrir estações de rádio | Ação do usuário |
| MusicBrainz / LRCLIB | Artista, faixa e duração | Identificação e letras | Ação do usuário |
| Podcast Index | Termo de busca e token configurado | Descobrir podcasts | Token e ação do usuário |
| PeerTube | Termo de busca | Descobrir vídeos | Ação do usuário |

Evidências: `dj/DjRecognizer.kt:23-166`, `dj/DjSuggest.kt:17-83`, `podcast/PodcastTranscribe.kt:260-536`, `sync/LastFm.kt:13-31`, `podcast/PodcastNet.kt:13-42,162-236`, `core/RadioBrowser.kt:27-58`, `sync/Lyrics.kt:279-310`, `cast/CastBridge.kt:58-176`, `cast/PulsaCastOptionsProvider.kt:8-18`, `playback/PlaybackService.kt:786-794`, `app/src/main/res/xml/automotive_app_desc.xml`.

O portal web do Pulsa guarda o identificador local e o token no `localStorage` do navegador. Não usa cookies de publicidade nem rastreadores de anúncios.

### 3.3.1 Retenção e exclusão nos terceiros

A retenção e o canal de exclusão de cada serviço foram conferidos um a um em **9 de dezembro de 2026**; a tabela completa, com as URLs das políticas, está em [`docs/TERCEIROS-PRIVACIDADE.md`](TERCEIROS-PRIVACIDADE.md).

| Serviço | Retenção | Exclusão |
|---|---|---|
| Google Gemini | **cota gratuita:** prompts/áudio usados para melhorar produtos, com revisão humana. **cota paga:** não são usados; logs por período limitado | conta Google (Takeout) e central do Gemini; logs de segurança não são excluíveis pelo app |
| AudD | dados da conta até você pedir a exclusão; conteúdo desidentificado pode ser usado para melhorar o serviço | `privacy@audd.io` |
| LRCLIB | termos de busca **agregados**, sem identidade e sem IP, e podem aparecer em listas públicas | pedidos pelo repositório do projeto |
| Radio Browser | **não publica política**; access log rotacionado (~10 dias) | nenhum canal |
| Internet Archive | **não informa prazo** (logs de servidor, cookies, e-mails) | `info@archive.org` |
| Podcast Index | logs de servidor apagados após **90 dias** | `delete@podcastindex.org` |
| Last.fm | "prazo razoavelmente necessário"; dados de registro enquanto a conta existir | `dp3@last.fm` |
| Deezer | **3 anos** (uso, busca, conteúdo), 10 anos (financeiro), +5 anos de arquivo | exclusão de conta nas configurações ou formulário de atendimento |
| MusicBrainz | IP em logs por **7 dias**; perfil público | exclusão de conta anonimiza os dados restantes |
| Apple/iTunes | pelo tempo necessário; compras e downloads retidos **≥10 anos** | privacy.apple.com |

**Apagar no Pulsa não apaga nos terceiros:** cada serviço tem prazo e canal próprios.

## 4. Permissões

| Permissão | Necessidade real |
|---|---|
| `READ_MEDIA_AUDIO`, `READ_MEDIA_VIDEO`, armazenamento legado de leitura | Ler os arquivos de mídia autorizados pelo usuário |
| `RECORD_AUDIO` | Mãos-livres, comandos de voz, identificação da música em reprodução e a palavra de ativação personalizada (processada só no aparelho; fica guardado apenas o desenho de energia da palavra, nunca a gravação) |
| `CAMERA` | Ler o QR Code usado para entrar em uma sessão “ouvir juntos” |
| `POST_NOTIFICATIONS` | Controles de reprodução, atualizações e avisos de serviço |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Serviços online, sincronização, atualização, podcasts, rádio e mídia em streaming |
| `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE` | Descoberta e servidor DLNA para TVs na rede local |
| `WRITE_SETTINGS` | Permitir que o sistema defina um toque ou alarme criado pelo app |
| `REQUEST_INSTALL_PACKAGES` | Instalar atualizações do Pulsa |

Declarações: `app/src/main/AndroidManifest.xml:4-32`.

O aplicativo não solicita permissões para contatos, agenda, SMS, localização, histórico de chamadas ou fototeca.

## 5. Armazenamento e segurança

- O servidor público padrão usa HTTPS: `https://pulsa.3.151.24.62.sslip.io` (`core/Settings.kt:76-83`). HTTPS é o padrão: o download de atualizações (`util/UpdateChecker.kt`) não aceita mais hosts em claro.
- O texto claro só é permitido para os hosts LAN/loopback conhecidos (`192.168.100.7` e `127.0.0.1`) e para as estações de rádio padrão que só oferecem stream em HTTP (`cast4.audiostream.com.br`, `centova17.ciclanohost.com.br`, `antena1.newradio.it`, `54.38.43.201`), declarados em `res/xml/network_security_config.xml`. A conexão de rádio é só de recebimento (áudio público); nenhum dado pessoal é enviado a esses servidores. Outros endereços em claro — incluindo servidores custom `http://` digitados pelo usuário — são bloqueados pelo sistema.
- O modo LAN, o servidor local e as integrações com TV/DLNA podem usar HTTP dentro da rede local nesses hosts. Token e dados podem atravessar a rede sem criptografia nesse modo.
- Ao projetar para uma TV, o app abre temporariamente um servidor HTTP na rede local para entregar o arquivo ao aparelho receptor (`cast/CastBridge.kt:58-76`); ele só fica ativo durante a sessão de projeção.
- Tokens e segredos usam o Android Keystore quando disponível (`core/Settings.kt:327-360`).
- Os logs locais têm limite de tamanho e removem parâmetros de consulta dos endereços registrados (`core/CrashLogger.kt:30,51,84`).
- A página desta política é uma cópia local, sem JavaScript e sem carregamento de recursos de rede.

## 6. Backup e transferência do Android

As preferências compartilhadas são excluídas do backup automático e da transferência entre aparelhos. As regras estão em:

- `app/src/main/res/xml/backup_rules.xml:7-9`
- `app/src/main/res/xml/data_extraction_rules.xml:6-13`

O banco da biblioteca, o aprendizado da DJ, transcrições, letras e transferimentos podem integrar o backup ou a transferência de dados do sistema operacional, pois ficam nos diretórios de banco e arquivos do app.

## 7. Retenção

- **Dados locais:** permanecem até serem removidos pela pessoa, pela limpeza de dados, pela desinstalação ou por uma nova restauração de backup.
- **Dados do servidor:** permanecem enquanto forem necessários à conta, à sincronização, ao player web ou ao diagnóstico. O aplicativo não apresenta um prazo automático de retenção ao usuário.
- **Logs locais:** são limitados em tamanho e substituídos à medida que novos erros são registrados.

## 8. Exclusão

### Dados locais

Use a limpeza do aplicativo, remova os dados do Pulsa nas configurações do Android ou desinstale o app. O backup manual em JSON é um arquivo separado e controlado pela pessoa.

### Dados do servidor

Envie um pedido para `cleberleonheart@gmail.com`, informando o e-mail, telefone ou ID da conta. A exclusão pode exigir verificação para não remover a conta de outra pessoa.

Dados que sejam necessários para cumprir uma obrigação legal, prevenir abuso ou investigar um incidente de segurança podem precisar ser mantidos pelo período estritamente necessário.

### Dados nos terceiros

Apagar no Pulsa não apaga nos serviços externos. Cada um guarda o seu próprio prazo de retenção e tem o seu próprio canal de exclusão — a tabela está na seção 3.3.1 e em [`docs/TERCEIROS-PRIVACIDADE.md`](TERCEIROS-PRIVACIDADE.md).

## 9. Crianças e uso em família

O Pulsa não é direcionado a crianças. O aplicativo oferece um modo família opcional, com senha, limite de volume, filtro por palavra e bloqueio de rádio e transmissões ao vivo. O responsável deve configurar e supervisionar esse modo.

## 10. Alterações

Esta política será atualizada quando o tratamento de dados mudar ou quando novos recursos forem adicionados. A data no início do documento e a versão exibida dentro do aplicativo identificam o texto vigente.
