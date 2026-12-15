# AGENTS.md — Pulsa

Instruções para agentes que trabalham neste repositório.

## GitHub e CI

- Sempre que executar `git push`, **aguarde 5 segundos** e rode `gh run watch --exit-status`
  (ou `gh run list --limit 1`) para verificar se o workflow de CI/GitHub Actions passou.
- Se o build ou deploy falhar, leia os logs com `gh run view --log-failed` e **corrija o
  problema** antes de considerar a tarefa concluída.
- O workflow é `.github/workflows/build.yml` e roda, entre outras coisas,
  `./gradlew :app:testDebugUnitTest --console=plain` — ou seja, **os testes unitários rodam
  no CI**. Um teste novo entra no CI sem configuração extra.

## Ambiente local

- O Android SDK fica em `~/Android/Sdk` (platform 34 e build-tools 34). Ele **não** está no
  `PATH` e `ANDROID_HOME` não está exportado: exporte antes de rodar o Gradle.
- A máquina tem 2,7 GB de RAM e 4 núcleos, sem swap. O `gradle.properties` pede `-Xmx3g`
  (o certo para o CI), mas localmente o daemon é **OOM-killed** com isso. Use:
  ```bash
  cd /home/cleberleonheart/pulsa
  ANDROID_HOME=$HOME/Android/Sdk ANDROID_SDK_ROOT=$HOME/Android/Sdk \
  GRADLE_USER_HOME=$PWD/.gradle \
  ./gradlew :app:testDebugUnitTest --no-daemon \
    -Dorg.gradle.jvmargs='-Xmx1400m -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8'
  ```
  `GRADLE_USER_HOME` apontando para o repo é obrigatório: o `~/.gradle` da home não deixa
  criar o lock file do wrapper.
- O `compileDebugKotlin` do app inteiro leva **mais de uma hora** nessa máquina. Se o build
  for cancelado por timeout, **rode de novo**: o cache de compilação faz a segunda rodada
  chegar bem mais rápido. Para tarefas longas, prefira `nohup ... &` com log em arquivo a
  um comando com timeout.
- Não deixe dois builds do Gradle ao mesmo tempo: eles disputam a RAM e os dois morrem.

## Regras do projeto

- O código é **Kotlin puro** (sem `Android` nos parsers): a parte que decide fica em
  funções/objetos puros, testáveis sem aparelho; a parte que toca Android fica em volta.
  Ao mexer num parser, mantenha essa separação — é ela que permite testar sem emulador.
- Comentários explicam **o porquê**, não o o quê. O estilo do projeto é afirmar a decisão e
  a razão (e often times o fato medido em arquivo real), não descrever a linha.
- Write de arquivo novo: use `write`; alteração pontual: use `edit`.
- Não sobrescreva trabalho do usuário sem investigar antes: `git status` e `git log` antes
  de editar.
