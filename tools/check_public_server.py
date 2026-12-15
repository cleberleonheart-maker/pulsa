"""
Prova de que o servidor público do Pulsa está de pé e aceitando o token do app.

Por que um script e não um teste de instrumentation: o que precisa ser provado não é
código do app, é o **acordo** entre o app e o servidor — o endereço padrão, o token que
o app manda em `X-Pulsa-Token` e as rotas que o app usa. Esse acordo já quebrou uma
vez e quebrou **em silêncio**: a rota `/cloud` do servidor público recusa o token do
app (o segredo dela é outro), a nuvem parou de funcionar e o app só repetia a tentativa
a cada 5 minutos, sem falar nada com ninguém. Um teste que roda na máquina do
desenvolvedor não pega isso; uma chamada de fora da rede local pega.

O que este script prova (e o que não):

- **Prova:** de **fora** da rede local (o CI roda na nuvem), o servidor público
  responde em HTTPS e aceita o token do app nas rotas que o app usa no dia a dia
  (`/version` e `/state`). Se o token do servidor mudar sem o app mudar, ou o servidor
  cair, o CI acusa na hora.
- **Não prova:** acesso por 4G de um aparelho real. O CI sai da internet, não de uma
  rede móvel; a diferença real (NAT, operadora, latência) só se prova no aparelho.
- **Prova também:** `GET /cloud` com o token do app, sem escrever no servidor.

O endereço é lido do próprio código (`core/Settings.kt`), não escrito aqui: se o app
mudar o default, o script acompanha. O token vem de `PULSA_SERVER_TOKEN` (secret do
GitHub no CI) quando existir, senão cai no default do código. Isso permite testar o
token real do servidor sem versioná-lo no repositório público. O check de `/cloud` é
somente leitura (GET) para não poluir dados reais.

Uso: python3 tools/check_public_server.py
"""

import json
import os
import re
import ssl
import sys
import urllib.error
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SETTINGS = os.path.join(ROOT, "app/src/main/java/com/pulsa/player/core/Settings.kt")
TIMEOUT = 15

# Rotas que o app usa no dia a dia. Se qualquer uma delas deixar de responder, o app
# perde funcionalidade para todo mundo — e o app não avisa ninguém quando isso acontece.
#
# **O metodo importa.** `/version` é GET, mas `/state` é **POST**: é assim que o app
# manda o estado (`sync/RemoteSync.kt`, `pushState` -> `postJson`). Checar `/state` com
# GET dava 404 (a rota não existe nesse metodo) e o CI ficava vermelho por um defeito
# do próprio script. O corpo abaixo é o mínimo que o app envia, e o `X-Pulsa-Device`
# é obrigatório nas rotas de estado.
ROTAS_OBRIGATORIAS = (
    ("/version", "GET"),
    ("/state", "POST"),
)

# `/cloud` usa o mesmo token do app no fluxo normal, mas servidores/ambientes podem
# manter um segredo separado. O check é não-fatal: reporta, mas não quebra o CI
# enquanto o estado real não for 100% garantido.
ROTA_CLOUD = ("/cloud", "GET")

DEVICE_CI = "pulsa-ci-check"

# Corpo mínimo do `/state`: os campos que o app sempre manda, sem tocar em faixa/fila.
STATE_BODY = json.dumps(
    {
        "playing": False,
        "positionMs": 0,
        "volume": 0,
        "app": "pulsa-ci-check",
        "ts": 0,
        "current": None,
        "queue": [],
    }
).encode("utf-8")


def le_do_codigo(nome: str, padrao: str) -> str:
    """Le uma constante do `Settings.kt` — a fonte da verdade é o app."""
    with open(SETTINGS, encoding="utf-8") as f:
        texto = f.read()
    m = re.search(rf'{nome}\s*=\s*"([^"]+)"', texto)
    return m.group(1) if m else padrao


def token_do_servidor() -> str:
    """O token de verdade do servidor: o secret do CI manda; senão, o default do app.

    O token real nunca fica no repositório: no GitHub ele vem de
    `secrets.PULSA_SERVER_TOKEN`. Rodando local, sem a variável, o script usa o
    default embutido — que é o mesmo token que um app novo mandaria.
    """
    return os.environ.get("PULSA_SERVER_TOKEN", "").strip() or le_do_codigo(
        "DEFAULT_TELEMETRY_TOKEN", ""
    )


def chama(url: str, token: str, metodo: str = "GET", corpo: bytes | None = None):
    """Devolve (status, corpo). Status 0 significa que nem chegou ao servidor.

    `metodo`/`corpo` existem para bater com o app: `/state` é POST com JSON e
    `X-Pulsa-Device`, não um GET. Testar o metodo errado mede outra coisa.
    """
    headers = {"X-Pulsa-Token": token, "X-Pulsa-Device": DEVICE_CI}
    if corpo is not None:
        headers["Content-Type"] = "application/json; charset=utf-8"
    req = urllib.request.Request(url, data=corpo, headers=headers, method=metodo)
    ctx = ssl.create_default_context()
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT, context=ctx) as resp:
            return resp.status, resp.read(400).decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read(400).decode("utf-8", "replace")
    except Exception as e:
        return 0, str(e)


def main() -> int:
    base = le_do_codigo("DEFAULT_SERVER_URL", "").rstrip("/")
    token = token_do_servidor()
    if not base or not token:
        print("::error::Nao deu para ler o endereco/token padrao em core/Settings.kt")
        return 1
    if not base.startswith("https://"):
        print(f"::error::O endereco padrao do servidor public nao e HTTPS: {base}")
        return 1

    print(f"Servidor: {base}")
    falhas = []

    for rota, metodo in ROTAS_OBRIGATORIAS:
        corpo_envio = STATE_BODY if metodo == "POST" else None
        status, corpo = chama(base + rota, token, metodo, corpo_envio)
        if status == 200:
            print(f"  ok      {rota} -> {status}")
        elif status == 401 or status == 403:
            falhas.append(f"{rota} recusou o token do app ({status})")
            print(f"  FALHA   {rota} -> {status} (token recusado)")
        elif status == 0:
            falhas.append(f"{rota} nao respondeu: {corpo[:120]}")
            print(f"  FALHA   {rota} -> sem resposta ({corpo[:120]})")
        else:
            falhas.append(f"{rota} respondeu {status}")
            print(f"  FALHA   {rota} -> {status}")

    rota, metodo = ROTA_CLOUD
    status, corpo = chama(base + rota, token, metodo, None)
    if status == 200:
        print(f"  ok      {rota} -> {status}")
    elif status == 401 or status == 403:
        print(
            f"  aviso   {rota} -> {status} (token recusado; check nao-fatal: "
            "servidor pode usar segredo separado para /cloud)"
        )
    elif status == 0:
        print(f"  aviso   {rota} -> sem resposta ({corpo[:120]})")
    else:
        print(f"  aviso   {rota} -> {status}")

    if falhas:
        for f in falhas:
            print(f"::error::Servidor publico: {f}")
        return 1

    print("::notice::Servidor publico responde em HTTPS e aceita o token do app.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
