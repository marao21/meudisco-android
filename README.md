# Meu Disco

App Android que usa a **sua conta do Telegram como disco**: os arquivos sobem
para as suas Mensagens Salvas e aparecem no gerenciador de arquivos do celular,
na fonte **Meu Disco**.

E a ideia do *Xerife TeleDisco* (Windows) feita para o Android. No Windows ele
monta uma letra de unidade; no Android nenhum app comum monta volume, entao
aqui o disco entra como **fonte de documentos do sistema** (`DocumentsProvider`)
— a mesma prateleira onde moram Drive e Dropbox.

## O que ja faz

- Credencial do Telegram digitada dentro do app, com o passo a passo na tela.
- Login na conta: abas **QR Code** e **Telefone**, como no app de PC. O QR
  aparece desenhado; o telefone pede o codigo e, se houver, a senha da
  verificacao em duas etapas.
- Guardar arquivo: escolhe pelo seletor do Android e sobe.
- Arquivo grande e **fatiado em partes de 512 MB**, uma mensagem por parte, e
  remontado na leitura.
- Transferencia roda em **servico de primeiro plano**, com notificacao e
  progresso: nao morre quando a tela apaga.
- Baixar, abrir em outro app e apagar (apagar tira as mensagens do Telegram).
- **Reler o disco**: varre as Mensagens Salvas e reconstroi a lista. E o que faz
  tudo reaparecer depois de reinstalar o app ou trocar de aparelho — a ficha de
  cada arquivo viaja na legenda da mensagem, nao so no banco local.
- O disco aparece no gerenciador de arquivos e em qualquer tela de "escolher
  arquivo" do Android, com as pastas e tudo.
- **Pastas**: criar, entrar, guardar arquivo dentro, apagar com o que tem
  dentro. O caminho viaja na legenda da mensagem, entao as pastas voltam junto
  com os arquivos em outro aparelho.
- **Link direto do arquivo**: video sai com endereco terminando em `.mp4` e
  imagem em `.jpg`, servidos pela CDN do Telegram, que aceita faixa (da para
  arrastar o video) e manda `Access-Control-Allow-Origin: *`. Para isso a copia
  publica vai como video/imagem, nao como documento. O que nao for midia fica
  com o link da pagina do post.
- **Link para navegador**, em um toque: o app cria sozinho, na primeira vez,
  um canal publico de endereco sorteado que serve de vitrine, copia o arquivo
  para la e devolve um `t.me/...` ja na area de transferencia. Abre em qualquer
  navegador, com ou sem Telegram instalado. So vai para a vitrine o que voce
  mandar virar link, e da para tirar depois.
- **Mover de pasta**: no menu de tres pontinhos do arquivo. A legenda da
  mensagem no Telegram e reescrita junto, entao a mudanca sobrevive ao
  "Reler o disco" e vale em qualquer aparelho.
- **Compartilhar**: botao em cada arquivo e no visor. Traz do Telegram se
  precisar e abre o Compartilhar do Android — WhatsApp, Telegram, e-mail,
  Bluetooth, mandar para o computador, o que estiver no aparelho.
- **Receber do Compartilhar**: o Meu Disco aparece na lista de apps quando voce
  compartilha algo de qualquer lugar do celular. O arquivo vai para a pasta que
  estiver aberta no app.
- **Visor dentro do app**: video e audio tocam com controle de player, imagem
  abre na tela. Video e audio de uma parte so tocam **em fluxo** — o player
  pede os pedacos ao Telegram conforme precisa, sem baixar tudo antes.

## Sem internet

A lista sai do catalogo local, entao ela aparece inteira mesmo offline. O que
abre de verdade e o que esta no aparelho: **Deixar no aparelho**, no menu do
arquivo, baixa e guarda fora do cache, onde o Android nao limpa. Quem esta
guardado aparece marcado com "- no aparelho".

Envio e download pedidos sem linha nao dao erro: voltam para a fila e seguem
sozinhos quando a internet volta. Uma faixa no alto diz como esta a conexao.

## O que ainda nao faz

- Fluxo so vale para arquivo de uma parte. Video acima de 512 MB, que foi
  fatiado, ainda baixa inteiro antes de tocar.
- Abrir pelo gerenciador de arquivos baixa o arquivo inteiro antes; o fluxo
  por ali pediria `openProxyFileDescriptor`.
- Escrever pelo gerenciador de arquivos: por ali so da para ler e apagar.
  Enviar e dentro do app.
- Progresso de download e por parte, nao byte a byte.

## O apiId do Telegram

O TDLib exige um `apiId`/`apiHash`. Sao de graca e so precisam ser pegos uma
vez, em <https://my.telegram.org> -> **API development tools**.

Ha duas portas, e **a digitada no app ganha**:

- **No proprio app** (o caminho normal): na primeira abertura o app mostra a
  tela *Primeira vez por aqui*, com o passo a passo e os dois campos. Fica
  guardado no aparelho. Nao precisa recompilar nada.
- **No `local.properties`**, para ja sair embutido no APK:

```
telegram.apiId=1234567
telegram.apiHash=0123456789abcdef0123456789abcdef
```

**Nao comite o `local.properties`** — ele ja esta no `.gitignore`.

## Compilar

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"; .\gradlew assembleDebug
```

O APK sai em `app/build/outputs/apk/debug/app-debug.apk` (~54 MB; o TDLib
sozinho pesa 20 MB por ABI). So `arm64-v8a` e `armeabi-v7a` entram — celular e
tablet. Para rodar em emulador x86, acrescente `"x86_64"` no `abiFilters` do
`app/build.gradle.kts`.

## Instalar no celular

Por cabo, com depuracao USB ligada:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
```

Ou copie o APK para o celular e abra (vai pedir para liberar "instalar apps
desconhecidos").

## Como esta montado

| Arquivo | O que e |
| --- | --- |
| `Td.kt` | Uma instancia do TDLib para o app, o fluxo de login e `pedir()`, que transforma a API de callback em `suspend` |
| `Disco.kt` | O disco: subir (com fatiamento), baixar (com remontagem), varrer o chat, apagar. A ficha JSON na legenda e o formato do disco |
| `Indice.kt` | Catalogo local em SQLite. Atalho, nao a verdade: a verdade esta nas legendas |
| `Fila.kt` + `ServicoTransferencia.kt` | A fila de transferencias e o servico de primeiro plano que a executa |
| `Fluxo.kt` | `DataSource` do player que le o arquivo pelo TDLib por faixa, sem baixar tudo |
| `Visor.kt` | A tela que toca video e audio e mostra imagem |
| `DiscoProvider.kt` | O `DocumentsProvider`: e isto que faz o disco, com pastas, aparecer no gerenciador de arquivos |
| `MainActivity.kt` | As telas, em Compose: login e lista |

## Avisos honestos

- **2 GB por mensagem** (4 GB com Premium) e o teto do Telegram; por isso o
  fatiamento. Para subir, a parte e copiada para o cache antes — precisa desse
  tanto de espaco livre temporario.
- Nao da para editar um arquivo no lugar: so reescrever a parte. Isto e um cofre
  de arquivos, nao um disco onde se roda programa.
- Usar o Telegram como armazenamento em massa nao e o uso que eles pretendem, e
  conta pesada pode ser limitada. O risco e seu.
