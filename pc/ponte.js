'use strict'
const { contextBridge, ipcRenderer } = require('electron')

const chamar = (nome) => (...a) => ipcRenderer.invoke(nome, ...a)

contextBridge.exposeInMainWorld('cloudbox', {
  estado: chamar('estado'),
  telefone: chamar('telefone'),
  codigo: chamar('codigo'),
  senha: chamar('senha'),
  qr: chamar('qr'),
  sair: chamar('sair'),
  sincronizar: chamar('sincronizar'),
  lista: chamar('lista'),
  escolher: chamar('escolher'),
  guardar: chamar('guardar'),
  criarPasta: chamar('criarPasta'),
  abrir: chamar('abrir'),
  salvarComo: chamar('salvarComo'),
  apagar: chamar('apagar'),
  link: chamar('link'),
  abrirFora: chamar('abrirFora'),
  aoMudar: (f) => ipcRenderer.on('mudou', () => f()),
  aoPorta: (f) => ipcRenderer.on('porta', (_e, p) => f(p)),
  aoTarefa: (f) => ipcRenderer.on('tarefa', (_e, t) => f(t)),
  aoAndamento: (f) => ipcRenderer.on('andamento', (_e, a) => f(a)),
})
