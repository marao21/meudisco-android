'use strict'
// O canal publico que da endereco de navegador para um arquivo.

const fs = require('fs')
const path = require('path')
const https = require('https')
const crypto = require('crypto')
const { app } = require('electron')
const D = require('./disco')

const arquivoVitrine = () => path.join(app.getPath('userData'), 'vitrine.json')

function lembrada () {
  try { return JSON.parse(fs.readFileSync(arquivoVitrine(), 'utf8')) } catch (_) { return {} }
}
function lembrar (v) {
  try { fs.writeFileSync(arquivoVitrine(), JSON.stringify(v)) } catch (_) {}
}

function sortearEndereco () {
  const letras = 'abcdefghijklmnopqrstuvwxyz'
  const tudo = letras + '0123456789'
  let s = 'c'
  for (let i = 0; i < 11; i++) s += tudo[crypto.randomInt(tudo.length)]
  return s
}

async function garantir (cliente) {
  const v = lembrada()
  if (v.chat && v.usuario) {
    try {
      await cliente.invoke({ _: 'getChat', chat_id: v.chat })
      return v
    } catch (_) {}
    try {
      const achado = await cliente.invoke({ _: 'searchPublicChat', username: v.usuario })
      const novo = { chat: achado.id, usuario: v.usuario }
      lembrar(novo)
      return novo
    } catch (_) {}
  }

  const chat = await cliente.invoke({
    _: 'createNewSupergroupChat', title: 'CloudBox', is_channel: true,
    description: 'Links do CloudBox', for_import: false,
  })
  const idSuper = chat.type.supergroup_id

  let ultimo = null
  for (let i = 0; i < 8; i++) {
    const tentativa = sortearEndereco()
    try {
      await cliente.invoke({
        _: 'setSupergroupUsername', supergroup_id: idSuper, username: tentativa,
      })
      const guardar = { chat: chat.id, usuario: tentativa }
      lembrar(guardar)
      try { await cliente.invoke({ _: 'getChat', chat_id: chat.id }) } catch (_) {}
      return guardar
    } catch (e) {
      ultimo = e
      const r = (e && e.message) || ''
      if (!/OCCUPIED|INVALID|PURCHASE/i.test(r)) throw e
    }
  }
  throw new Error('nao consegui um endereco livre para o canal: ' + ((ultimo && ultimo.message) || ''))
}

function pegarPagina (url) {
  return new Promise((ok) => {
    https.get(url, { headers: { 'User-Agent': 'Mozilla/5.0 (Windows) CloudBox' } }, (r) => {
      if (r.statusCode !== 200) { r.resume(); return ok(null) }
      let t = ''
      r.setEncoding('utf8')
      r.on('data', (p) => { t += p })
      r.on('end', () => ok(t))
    }).on('error', () => ok(null))
  })
}

function conferir (url, quero) {
  return new Promise((ok) => {
    const u = new URL(url)
    const req = https.request(
      { method: 'HEAD', hostname: u.hostname, path: u.pathname + u.search,
        headers: { 'User-Agent': 'Mozilla/5.0 (Windows) CloudBox' } },
      (r) => {
        const tipo = String(r.headers['content-type'] || '').toLowerCase()
        const tam = Number(r.headers['content-length'] || 0)
        r.resume()
        ok(quero === 'video' ? tipo.startsWith('video/') && tam > 200000 : tipo.startsWith('image/'))
      }
    )
    req.on('error', () => ok(false))
    req.end()
  })
}

async function endereco (linkDoPost, quero) {
  const html = await pegarPagina(linkDoPost.split('?')[0] + '?embed=1')
  if (!html) return null
  let achado = null
  if (quero === 'video') {
    const m = html.match(/<video[^>]+src="(https:\/\/cdn\d*\.telesco\.pe\/file\/[^"]+)"/)
    achado = m && m[1]
  } else {
    const re = /background-image:\s*url\('(https:\/\/cdn\d*\.telesco\.pe\/file\/[^']+)'\)/g
    let m
    while ((m = re.exec(html))) {
      const antes = html.slice(Math.max(0, m.index - 220), m.index)
      if (/user_photo|author_photo|video_thumb|video_wrap|video_player/.test(antes)) continue
      achado = m[1]; break
    }
  }
  if (!achado) return null
  return (await conferir(achado, quero)) ? achado : null
}

const espera = (ms) => new Promise((r) => setTimeout(r, ms))

async function criar ({ cliente, a, chatDisco, conteudoDe, esperarEnvio, trazer, avisar }) {
  if (a.partes > 1) {
    throw new Error(a.nome + ' esta em ' + a.partes + ' partes; link so para arquivo de uma peca')
  }
  const tipo = D.tipoDe(a.mime, a.nome)
  const v = await garantir(cliente)

  avisar('tarefa', { nome: a.nome, estado: 'publicando' })

  // Primeiro de graca: apontar para o arquivo que ja esta no Telegram.
  let publicada = null
  const m0 = await cliente.invoke({ _: 'getMessage', chat_id: chatDisco, message_id: a.partesMsg[0].msg })
  const c0 = conteudoDe(m0)
  const remoto = c0 && c0.arquivo.remote && c0.arquivo.remote.id

  const comoMidia = (entrada) =>
    tipo === 'video'
      ? { _: 'inputMessageVideo', video: entrada, supports_streaming: true, added_sticker_file_ids: [] }
      : tipo === 'imagem'
        ? { _: 'inputMessagePhoto', photo: entrada, added_sticker_file_ids: [] }
        : null

  // Mensagem recem-mandada ainda nao tem endereco: o Telegram responde
  // "Message is not sent yet" se a gente pedir cedo demais. Entao sempre
  // esperamos ela firmar antes de usar.
  const firmar = async (m) => (m && m.sending_state) ? await esperarEnvio(m) : m

  let ultimaFalha = null
  const mandar = async (conteudo) => {
    try {
      const p = await cliente.invoke({
        _: 'sendMessage', chat_id: v.chat, input_message_content: conteudo,
        options: { _: 'messageSendOptions', disable_notification: true },
      })
      return await firmar(p)
    } catch (e) { ultimaFalha = e; return null }
  }

  if (remoto) {
    const c = comoMidia({ _: 'inputFileRemote', id: remoto })
    if (c) publicada = await mandar(c)
  }
  if (!publicada && (tipo === 'video' || tipo === 'imagem')) {
    avisar('tarefa', { nome: a.nome, estado: 'preparando a copia' })
    const local = await trazer(a.id)
    const c = comoMidia({ _: 'inputFileLocal', path: local })
    if (c) publicada = await mandar(c)
  }
  if (!publicada && (tipo === 'video' || tipo === 'imagem')) {
    // Video e imagem tem que sair como midia: so assim o arquivo ganha
    // endereco proprio e abre fora do Telegram. Virar documento aqui daria
    // um link que leva de volta para o Telegram, que nao serve.
    throw ultimaFalha || new Error('o Telegram nao aceitou ' + a.nome + ' como midia')
  }
  if (!publicada) {
    const copia = await cliente.invoke({
      _: 'forwardMessages', chat_id: v.chat, from_chat_id: chatDisco,
      message_ids: [a.partesMsg[0].msg], send_copy: true, remove_caption: true,
      options: { _: 'messageSendOptions', disable_notification: true },
    })
    publicada = await firmar((copia.messages || [])[0])
  }
  if (!publicada) throw new Error('o Telegram nao copiou o arquivo para o canal')

  const doPost = (await cliente.invoke({
    _: 'getMessageLink', chat_id: v.chat, message_id: publicada.id,
  })).link

  let direto = null
  for (let i = 0; i < 4 && !direto; i++) {
    if (i > 0) await espera(1500)
    direto = await endereco(doPost, tipo === 'imagem' ? 'foto' : 'video')
  }

  avisar('tarefa', null)

  if (tipo !== 'video' && tipo !== 'imagem') return doPost
  const post = doPost.split('t.me/')[1].split('?')[0]
  let url = D.PAGINA + '#' + post
  if (direto) {
    url += '&u=' + encodeURIComponent(direto) + '&t=' + (tipo === 'imagem' ? 'i' : 'v')
  }
  return url
}

module.exports = { criar }
