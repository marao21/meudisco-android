'use strict'
// CloudBox no PC. O mesmo disco do celular: as mensagens salvas da sua
// conta do Telegram, com a ficha de cada arquivo na legenda.

const { app, BrowserWindow, ipcMain, dialog, shell } = require('electron')
const path = require('path')
const fs = require('fs')
const tdl = require('tdl')
const { getTdjson } = require('prebuilt-tdlib')
const D = require('./disco')

// ---- credencial do Telegram ----
let CHAVE = { apiId: 0, apiHash: '' }
try {
  CHAVE = require('./credenciais.json')
} catch (_) {
  CHAVE = {
    apiId: Number(process.env.TG_API_ID || 0),
    apiHash: process.env.TG_API_HASH || '',
  }
}

let janela = null
let cliente = null
let meuId = 0
let chatDisco = 0
let porta = { nome: 'iniciando' }
let indice = []       // {id,nome,tamanho,mime,partes,caminho,criado,partesMsg:[{i,msg,t}]}
let pastas = new Set()
let links = {}        // id -> url

const pastaDados = () => app.getPath('userData')
const arquivoIndice = () => path.join(pastaDados(), 'indice.json')
const arquivoLinks = () => path.join(pastaDados(), 'links.json')

function avisar (canal, dado) {
  if (janela && !janela.isDestroyed()) janela.webContents.send(canal, dado)
}

function mudarPorta (nova) {
  porta = nova
  avisar('porta', porta)
}

function guardarEmDisco () {
  try {
    fs.writeFileSync(arquivoIndice(), JSON.stringify({ indice, pastas: [...pastas] }))
    fs.writeFileSync(arquivoLinks(), JSON.stringify(links))
  } catch (_) {}
}

function lerDoDisco () {
  try {
    const j = JSON.parse(fs.readFileSync(arquivoIndice(), 'utf8'))
    indice = j.indice || []
    pastas = new Set(j.pastas || [])
  } catch (_) {}
  try { links = JSON.parse(fs.readFileSync(arquivoLinks(), 'utf8')) } catch (_) {}
}

// ---- Telegram ----

function abrirCliente () {
  // Dentro de um pacote asar o tdjson nao e um arquivo de verdade e nao
  // carrega. O pacote vai sem asar, mas a troca abaixo salva o caso de
  // alguem empacotar de novo com ele.
  const caminhoTd = getTdjson().replace('app.asar' + path.sep, 'app.asar.unpacked' + path.sep)
  tdl.configure({ tdjson: caminhoTd })
  cliente = tdl.createClient({
    apiId: CHAVE.apiId,
    apiHash: CHAVE.apiHash,
    databaseDirectory: path.join(pastaDados(), 'td', 'banco'),
    filesDirectory: path.join(pastaDados(), 'td', 'arquivos'),
    tdlibParameters: {
      application_version: '1.0',
      device_model: 'PC',
      system_language_code: 'pt-br',
    },
  })

  cliente.on('error', (e) => console.error('td:', e))
  cliente.on('update', (u) => aoAtualizar(u))
  mudarPorta({ nome: 'iniciando' })
}

async function aoAtualizar (u) {
  if (u._ === 'updateAuthorizationState') {
    const e = u.authorization_state._
    if (e === 'authorizationStateWaitPhoneNumber') mudarPorta({ nome: 'telefone' })
    else if (e === 'authorizationStateWaitCode') mudarPorta({ nome: 'codigo' })
    else if (e === 'authorizationStateWaitPassword') mudarPorta({ nome: 'senha' })
    else if (e === 'authorizationStateWaitOtherDeviceConfirmation') {
      const alvo = u.authorization_state.link
      let desenho = null
      try {
        desenho = await require('qrcode').toDataURL(alvo, { margin: 1, width: 260 })
      } catch (_) {}
      mudarPorta({ nome: 'qr', link: alvo, desenho })
    } else if (e === 'authorizationStateReady') {
      const eu = await cliente.invoke({ _: 'getMe' })
      meuId = eu.id
      // As Mensagens Salvas sao a conversa consigo mesmo. Guardar o numero
      // nao basta: a biblioteca so procura em conversa que ela carregou,
      // e e isso que createPrivateChat faz.
      try {
        const chat = await cliente.invoke({ _: 'createPrivateChat', user_id: eu.id, force: true })
        chatDisco = chat.id
      } catch (_) {
        chatDisco = eu.id
      }
      mudarPorta({
        nome: 'dentro',
        nome_usuario: [eu.first_name, eu.last_name].filter(Boolean).join(' '),
      })
      sincronizar().catch((e) => {
        avisar('tarefa', { nome: (e && e.message) || String(e), estado: 'nao consegui ler o disco' })
      })
    } else if (e === 'authorizationStateClosed') {
      mudarPorta({ nome: 'iniciando' })
    }
  }

  if (u._ === 'updateFile' && u.file) {
    const f = u.file
    if (f.local && f.local.is_downloading_active) {
      avisar('andamento', {
        tipo: 'baixando', feito: f.local.downloaded_size, total: f.size || f.expected_size,
      })
    }
    if (f.remote && f.remote.is_uploading_active) {
      avisar('andamento', {
        tipo: 'enviando', feito: f.remote.uploaded_size, total: f.size || f.expected_size,
      })
    }
  }
}

function esperarEnvio (msgProvisoria) {
  return new Promise((aceita, recusa) => {
    const prazo = setTimeout(() => {
      cliente.off('update', ouvir)
      recusa(new Error('o envio demorou demais'))
    }, 6 * 60 * 60 * 1000)

    function ouvir (u) {
      if (u._ === 'updateMessageSendSucceeded' && u.old_message_id === msgProvisoria.id) {
        clearTimeout(prazo); cliente.off('update', ouvir); aceita(u.message)
      }
      if (u._ === 'updateMessageSendFailed' && u.old_message_id === msgProvisoria.id) {
        clearTimeout(prazo); cliente.off('update', ouvir)
        recusa(new Error((u.error && u.error.message) || 'o Telegram recusou'))
      }
    }
    cliente.on('update', ouvir)
  })
}

// ---- ler o disco ----

function conteudoDe (m) {
  const c = m.content
  if (!c) return null
  if (c._ === 'messageDocument') return { arquivo: c.document.document, legenda: c.caption && c.caption.text }
  if (c._ === 'messageVideo') return { arquivo: c.video.video, legenda: c.caption && c.caption.text }
  if (c._ === 'messagePhoto') {
    const maior = (c.photo.sizes || []).slice().sort((a, b) => a.photo.size - b.photo.size).pop()
    return maior ? { arquivo: maior.photo, legenda: c.caption && c.caption.text } : null
  }
  if (c._ === 'messageAudio') return { arquivo: c.audio.audio, legenda: c.caption && c.caption.text }
  return null
}

async function sincronizar () {
  const achados = new Map()
  const pastasNovas = new Set()
  let de = 0
  for (;;) {
    const lote = await cliente.invoke({
      _: 'searchChatMessages',
      chat_id: chatDisco,
      query: D.MARCA,
      from_message_id: de,
      offset: 0,
      limit: 100,
    })
    const msgs = lote.messages || []
    if (msgs.length === 0) break
    for (const m of msgs) {
      de = m.id
      const c = conteudoDe(m)
      if (!c) continue
      const f = D.lerFicha(c.legenda)
      if (!f) continue
      let a = achados.get(f.arquivo.id)
      if (!a) {
        a = Object.assign({}, f.arquivo, { criado: m.date * 1000, partesMsg: [] })
        achados.set(a.id, a)
        if (a.caminho) {
          const pedacos = a.caminho.split('/')
          let acc = ''
          for (const p of pedacos) { acc = acc ? acc + '/' + p : p; pastasNovas.add(acc) }
        }
      }
      a.partesMsg.push({ i: f.parte, msg: m.id, t: c.arquivo.size || c.arquivo.expected_size || 0 })
    }
  }
  indice = [...achados.values()].sort((a, b) => b.criado - a.criado)
  console.log('disco lido:', indice.length, 'arquivo(s) em', chatDisco)
  for (const a of indice) a.partesMsg.sort((x, y) => x.i - y.i)
  pastas = pastasNovas
  guardarEmDisco()
  avisar('mudou', null)
  return indice.length
}

// ---- guardar ----

async function mandarUm (caminhoLocal, a, parte, nomeNaMensagem) {
  const legenda = { _: 'formattedText', text: D.ficha(a, parte), entities: [] }
  const ehVideo = a.partes === 1 && D.tipoDe(a.mime, a.nome) === 'video'
  const entrada = { _: 'inputFileLocal', path: caminhoLocal }

  const conteudo = ehVideo
    ? { _: 'inputMessageVideo', video: entrada, supports_streaming: true, caption: legenda, added_sticker_file_ids: [] }
    : { _: 'inputMessageDocument', document: entrada, disable_content_type_detection: true, caption: legenda }

  const provisoria = await cliente.invoke({
    _: 'sendMessage', chat_id: chatDisco, input_message_content: conteudo,
  })
  return esperarEnvio(provisoria)
}

async function guardar (caminhos, ondeFica) {
  for (const origem of caminhos) {
    const info = fs.statSync(origem)
    const nome = path.basename(origem)
    const partes = Math.max(1, Math.ceil(info.size / D.PEDACO))
    const a = {
      id: D.novoId(), nome, tamanho: info.size, mime: D.mimeDoNome(nome),
      partes, caminho: ondeFica || '', criado: Date.now(), partesMsg: [],
    }

    avisar('tarefa', { nome, estado: 'enviando' })

    if (partes === 1) {
      const m = await mandarUm(origem, a, 0, nome)
      a.partesMsg.push({ i: 0, msg: m.id, t: info.size })
    } else {
      const temp = D.pastaTemporaria()
      try {
        for (let i = 0; i < partes; i++) {
          const inicio = i * D.PEDACO
          const fim = Math.min(info.size, inicio + D.PEDACO) - 1
          const pedacoNome = `${nome}.parte${i + 1}de${partes}`
          const destino = path.join(temp, pedacoNome)
          await new Promise((ok, erro) => {
            const entra = fs.createReadStream(origem, { start: inicio, end: fim })
            const sai = fs.createWriteStream(destino)
            entra.on('error', erro); sai.on('error', erro); sai.on('finish', ok)
            entra.pipe(sai)
          })
          avisar('tarefa', { nome, estado: `enviando parte ${i + 1} de ${partes}` })
          const m = await mandarUm(destino, a, i, pedacoNome)
          a.partesMsg.push({ i, msg: m.id, t: fim - inicio + 1 })
          fs.unlinkSync(destino)
        }
      } finally {
        try { fs.rmSync(temp, { recursive: true, force: true }) } catch (_) {}
      }
    }

    if (a.caminho) {
      let acc = ''
      for (const p of a.caminho.split('/')) { acc = acc ? acc + '/' + p : p; pastas.add(acc) }
    }
    indice.unshift(a)
    guardarEmDisco()
    avisar('mudou', null)
  }
  avisar('tarefa', null)
}

// ---- trazer de volta ----

function baixarArquivo (fileId) {
  return cliente.invoke({
    _: 'downloadFile', file_id: fileId, priority: 32, offset: 0, limit: 0, synchronous: true,
  })
}

async function juntar (a, destino) {
  const saida = fs.createWriteStream(destino)
  try {
    for (const p of a.partesMsg) {
      const m = await cliente.invoke({ _: 'getMessage', chat_id: chatDisco, message_id: p.msg })
      const c = conteudoDe(m)
      if (!c) throw new Error('a parte ' + p.i + ' sumiu')
      const f = await baixarArquivo(c.arquivo.id)
      await new Promise((ok, erro) => {
        const entra = fs.createReadStream(f.local.path)
        entra.on('error', erro); entra.on('end', ok); entra.pipe(saida, { end: false })
      })
    }
  } finally {
    saida.end()
  }
  await new Promise((ok) => saida.on('close', ok))
  return destino
}

function pastaCache () {
  const p = path.join(pastaDados(), 'cache')
  fs.mkdirSync(p, { recursive: true })
  return p
}

async function trazer (id, paraOndeVai) {
  const a = indice.find((x) => x.id === id)
  if (!a) throw new Error('arquivo nao esta na lista')
  const destino = paraOndeVai || path.join(pastaCache(), a.id + '-' + a.nome)
  if (fs.existsSync(destino) && fs.statSync(destino).size === a.tamanho) return destino
  avisar('tarefa', { nome: a.nome, estado: 'trazendo' })
  await juntar(a, destino)
  avisar('tarefa', null)
  return destino
}

// ---- link publico ----

const Vitrine = require('./vitrine')

// ---- janela ----

function criarJanela () {
  janela = new BrowserWindow({
    width: 1180, height: 760, minWidth: 900, minHeight: 600,
    backgroundColor: '#060B1C',
    autoHideMenuBar: true,
    title: 'CloudBox',
    icon: path.join(__dirname, 'tela', 'icone.png'),
    webPreferences: { preload: path.join(__dirname, 'ponte.js') },
  })
  janela.loadFile(path.join(__dirname, 'tela', 'index.html'))
}

app.whenReady().then(() => {
  lerDoDisco()
  criarJanela()
  if (!CHAVE.apiId || !CHAVE.apiHash) {
    mudarPorta({ nome: 'travou', recado: 'falta a credencial do Telegram nesta copia' })
  } else {
    try {
      abrirCliente()
    } catch (e) {
      mudarPorta({ nome: 'travou', recado: 'nao consegui abrir o Telegram: ' + ((e && e.message) || e) })
    }
  }
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) criarJanela()
  })
})

app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit() })

// ---- conversa com a tela ----

const pedir = (nome, f) => ipcMain.handle(nome, async (_e, ...args) => {
  try {
    if (!cliente && nome !== 'estado') {
      throw new Error('o Telegram ainda nao abriu nesta copia' +
        (porta.recado ? ' (' + porta.recado + ')' : ''))
    }
    return { ok: true, valor: await f(...args) }
  } catch (e) {
    return { ok: false, erro: (e && e.message) || String(e) }
  }
})

pedir('estado', async () => porta)
pedir('telefone', async (numero) =>
  cliente.invoke({ _: 'setAuthenticationPhoneNumber', phone_number: numero }))
pedir('codigo', async (c) => cliente.invoke({ _: 'checkAuthenticationCode', code: c }))
pedir('senha', async (s) => cliente.invoke({ _: 'checkAuthenticationPassword', password: s }))
pedir('qr', async () =>
  cliente.invoke({ _: 'requestQrCodeAuthentication', other_user_ids: [] }))
pedir('sair', async () => cliente.invoke({ _: 'logOut' }))

pedir('sincronizar', async () => sincronizar())
pedir('lista', async () => ({
  arquivos: indice.map((a) => ({
    id: a.id, nome: a.nome, tamanho: a.tamanho, mime: a.mime, partes: a.partes,
    caminho: a.caminho, criado: a.criado, tipo: D.tipoDe(a.mime, a.nome),
    link: links[a.id] || null,
  })),
  pastas: [...pastas],
}))

pedir('escolher', async () => {
  const r = await dialog.showOpenDialog(janela, {
    title: 'Guardar no CloudBox', properties: ['openFile', 'multiSelections'],
  })
  return r.canceled ? [] : r.filePaths
})
pedir('guardar', async (caminhos, onde) => guardar(caminhos, onde))
pedir('criarPasta', async (nome) => { pastas.add(nome); guardarEmDisco(); return true })

pedir('abrir', async (id) => 'file://' + (await trazer(id)).replace(/\\/g, '/'))

pedir('salvarComo', async (id) => {
  const a = indice.find((x) => x.id === id)
  const r = await dialog.showSaveDialog(janela, { defaultPath: a ? a.nome : 'arquivo' })
  if (r.canceled) return null
  await trazer(id, r.filePath)
  return r.filePath
})

pedir('apagar', async (id) => {
  const a = indice.find((x) => x.id === id)
  if (!a) return false
  await cliente.invoke({
    _: 'deleteMessages', chat_id: chatDisco,
    message_ids: a.partesMsg.map((p) => p.msg), revoke: true,
  })
  indice = indice.filter((x) => x.id !== id)
  delete links[id]
  guardarEmDisco()
  avisar('mudou', null)
  return true
})

pedir('link', async (id) => {
  const a = indice.find((x) => x.id === id)
  if (!a) throw new Error('arquivo nao esta na lista')
  if (links[id] && links[id].includes('&u=')) return links[id]
  const url = await Vitrine.criar({
    cliente, a, chatDisco, conteudoDe, esperarEnvio, trazer, avisar,
  })
  links[id] = url
  guardarEmDisco()
  avisar('mudou', null)
  return url
})

pedir('abrirFora', async (url) => shell.openExternal(url))
