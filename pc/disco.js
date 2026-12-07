'use strict'
// O disco, do lado do PC. Mesma ficha que o aplicativo do celular escreve
// na legenda de cada mensagem, entao os dois enxergam o mesmo disco.

const fs = require('fs')
const path = require('path')
const os = require('os')
const crypto = require('crypto')

const MARCA = '#meudisco'
const PEDACO = 512 * 1024 * 1024
const PAGINA = 'https://marao21.github.io/meudisco-android/ver/'

function ficha (a, parte) {
  const j = {
    v: 1, id: a.id, n: a.nome, t: a.tamanho, m: a.mime,
    p: parte, de: a.partes, c: a.caminho || '',
  }
  return MARCA + '\n' + JSON.stringify(j)
}

function lerFicha (legenda) {
  if (!legenda || !legenda.startsWith(MARCA)) return null
  try {
    const j = JSON.parse(legenda.slice(MARCA.length).trim())
    return {
      arquivo: {
        id: j.id,
        nome: j.n,
        tamanho: Number(j.t),
        mime: j.m || 'application/octet-stream',
        partes: Number(j.de),
        caminho: j.c || '',
        criado: 0,
      },
      parte: Number(j.p),
    }
  } catch (_) {
    return null
  }
}

function tipoDe (mime, nome) {
  const m = (mime || '').toLowerCase()
  const fim = (nome.split('.').pop() || '').toLowerCase()
  const v = ['mp4', 'mkv', 'avi', 'mov', 'webm', 'm4v', '3gp']
  const i = ['jpg', 'jpeg', 'png', 'gif', 'webp', 'bmp', 'heic']
  const s = ['mp3', 'm4a', 'aac', 'ogg', 'opus', 'wav', 'flac']
  if (m.startsWith('video/') || v.includes(fim)) return 'video'
  if (m.startsWith('image/') || i.includes(fim)) return 'imagem'
  if (m.startsWith('audio/') || s.includes(fim)) return 'audio'
  return 'outro'
}

function humano (n) {
  const u = ['B', 'KB', 'MB', 'GB', 'TB']
  let i = 0
  let x = Number(n)
  while (x >= 1024 && i < u.length - 1) { x /= 1024; i++ }
  return (i === 0 ? x : x.toFixed(1)).toString().replace('.', ',') + ' ' + u[i]
}

function mimeDoNome (nome) {
  const fim = (nome.split('.').pop() || '').toLowerCase()
  const tabela = {
    mp4: 'video/mp4', mkv: 'video/x-matroska', mov: 'video/quicktime',
    webm: 'video/webm', avi: 'video/x-msvideo',
    jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png',
    gif: 'image/gif', webp: 'image/webp',
    mp3: 'audio/mpeg', m4a: 'audio/mp4', wav: 'audio/wav', flac: 'audio/flac',
    pdf: 'application/pdf', zip: 'application/zip', txt: 'text/plain',
  }
  return tabela[fim] || 'application/octet-stream'
}

module.exports = {
  MARCA, PEDACO, PAGINA,
  ficha, lerFicha, tipoDe, humano, mimeDoNome,
  novoId: () => crypto.randomUUID(),
  pastaTemporaria: () => fs.mkdtempSync(path.join(os.tmpdir(), 'cloudbox-')),
}
