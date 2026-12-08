'use strict'
const cb = window.cloudbox
const $ = (s) => document.querySelector(s)

let tela = 'inicio'
let dados = { arquivos: [], pastas: [] }
let caminho = ''
let busca = ''

const humano = (n) => {
  const u = ['B', 'KB', 'MB', 'GB', 'TB']
  let i = 0; let x = Number(n)
  while (x >= 1024 && i < u.length - 1) { x /= 1024; i++ }
  return (i === 0 ? x : x.toFixed(1)).toString().replace('.', ',') + ' ' + u[i]
}
const dia = (ms) => new Date(ms).toLocaleDateString('pt-BR')
const escapar = (t) => String(t).replace(/[&<>"]/g, (c) =>
  ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]))

async function chamar (f, ...a) {
  const r = await f(...a)
  if (!r.ok) throw new Error(r.erro)
  return r.valor
}

// ---------- entrada ----------

function mostrarPorta (p) {
  const entrada = $('#entrada')
  const principal = $('#principal')
  if (p.nome === 'dentro') {
    entrada.classList.add('oculto')
    principal.classList.remove('oculto')
    recarregar()
    return
  }
  principal.classList.add('oculto')
  entrada.classList.remove('oculto')
  $('#passo-codigo').classList.toggle('oculto', p.nome !== 'codigo')
  $('#passo-senha').classList.toggle('oculto', p.nome !== 'senha')
  if (p.nome === 'qr') {
    trocarAba('qr')
    if (p.desenho) $('#qr').src = p.desenho
  }
  if (p.nome === 'travou') $('#recado-entrada').textContent = p.recado || 'deu problema'
  if (p.nome === 'iniciando') $('#recado-entrada').textContent = 'abrindo o disco...'
  if (p.nome === 'telefone') $('#recado-entrada').textContent = ''
}

function trocarAba (qual) {
  document.querySelectorAll('.aba').forEach((b) =>
    b.classList.toggle('ativa', b.dataset.aba === qual))
  $('#painel-telefone').classList.toggle('oculto', qual !== 'telefone')
  $('#painel-qr').classList.toggle('oculto', qual !== 'qr')
  if (qual === 'qr') cb.qr()
}

document.querySelectorAll('.aba').forEach((b) =>
  b.addEventListener('click', () => trocarAba(b.dataset.aba)))

// ---------- o numero se arruma sozinho ----------

// Guarda so os algarismos; o desenho (+55, parenteses, travessao) e feito
// na hora de mostrar. Quem for de fora do Brasil escreve o proprio codigo
// e o campo deixa, so nao enfeita.
function soDigitos (t) { return String(t).replace(/\D/g, '') }

function desenharTelefone (t) {
  const d = soDigitos(t)
  if (!d) return '+55 '
  if (!d.startsWith('55')) return '+' + d
  const r = d.slice(2)
  if (!r.length) return '+55 '
  if (r.length <= 2) return '+55 (' + r
  const ddd = r.slice(0, 2)
  const resto = r.slice(2)
  if (resto.length <= 4) return `+55 (${ddd}) ${resto}`
  const corte = resto.length > 8 ? 5 : 4
  return `+55 (${ddd}) ${resto.slice(0, corte)}-${resto.slice(corte, corte + 4)}`
}

const campoTel = $('#campo-telefone')
campoTel.value = '+55 '
campoTel.addEventListener('input', () => {
  campoTel.value = desenharTelefone(campoTel.value)
})
campoTel.addEventListener('focus', () => {
  if (!campoTel.value.trim()) campoTel.value = '+55 '
  // Deixa o cursor no fim, para nao escrever antes do codigo do pais.
  const fim = campoTel.value.length
  setTimeout(() => campoTel.setSelectionRange(fim, fim), 0)
})
campoTel.addEventListener('keydown', (e) => {
  if (e.key === 'Enter') $('#btn-telefone').click()
})
$('#campo-codigo').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') $('#btn-codigo').click()
})
$('#campo-senha').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') $('#btn-senha').click()
})

const tentar = async (f) => {
  try { $('#recado-entrada').textContent = ''; await f() } catch (e) {
    $('#recado-entrada').textContent = e.message
  }
}
$('#btn-telefone').onclick = () =>
  // Para o Telegram vai so o que ele entende: mais e algarismos.
  tentar(() => chamar(cb.telefone, '+' + soDigitos($('#campo-telefone').value)))
$('#btn-codigo').onclick = () =>
  tentar(() => chamar(cb.codigo, $('#campo-codigo').value.trim()))
$('#btn-senha').onclick = () =>
  tentar(() => chamar(cb.senha, $('#campo-senha').value))

// ---------- navegacao ----------

document.querySelectorAll('.item').forEach((b) => {
  b.addEventListener('click', () => {
    tela = b.dataset.tela
    caminho = ''
    document.querySelectorAll('.item').forEach((x) =>
      x.classList.toggle('ativa', x === b))
    desenhar()
  })
})

$('#busca').addEventListener('input', (e) => { busca = e.target.value.trim(); desenhar() })
$('#btn-reler').onclick = async () => {
  $('#btn-reler').textContent = 'Relendo...'
  try {
    const quantos = await chamar(cb.sincronizar)
    if (!quantos) alert('Nao achei nenhum arquivo do CloudBox nas suas Mensagens Salvas.')
  } catch (e) {
    alert('Nao consegui ler o disco: ' + e.message)
  }
  $('#btn-reler').textContent = 'Reler o disco'
  recarregar()
}
$('#btn-guardar').onclick = async () => {
  const caminhos = await chamar(cb.escolher)
  if (caminhos.length) chamar(cb.guardar, caminhos, caminho).catch((e) => alert(e.message))
}

async function recarregar () {
  dados = await chamar(cb.lista)
  desenhar()
}

// ---------- desenho ----------

function filtrados () {
  let v = dados.arquivos
  if (busca) v = v.filter((a) => a.nome.toLowerCase().includes(busca.toLowerCase()))
  return v
}

function desenhar () {
  const alvo = $('#conteudo')
  const v = filtrados()
  if (tela === 'inicio') alvo.innerHTML = telaInicio(v)
  else if (tela === 'arquivos') alvo.innerHTML = telaArquivos(v)
  else if (tela === 'fotos') alvo.innerHTML = telaFotos(v)
  else if (tela === 'links') alvo.innerHTML = telaLinks(v)
  else alvo.innerHTML = telaPerfil(v)
  ligarEventos()
}

function telaInicio (v) {
  const total = v.reduce((s, a) => s + a.tamanho, 0)
  const fotos = v.filter((a) => a.tipo === 'imagem').length
  const videos = v.filter((a) => a.tipo === 'video').length
  const comLink = v.filter((a) => a.link).length
  return `
    <div class="cartoes">
      <div class="cartao"><div class="numero">${v.length}</div><div class="fraco">arquivos</div></div>
      <div class="cartao"><div class="numero">${humano(total)}</div><div class="fraco">guardados · sem limite</div></div>
      <div class="cartao"><div class="numero">${videos}</div><div class="fraco">videos</div></div>
      <div class="cartao"><div class="numero">${fotos}</div><div class="fraco">fotos</div></div>
      <div class="cartao"><div class="numero">${comLink}</div><div class="fraco">com link</div></div>
    </div>
    <h2>Guardados por ultimo</h2>
    ${tabela(v.slice(0, 12))}`
}

function telaArquivos (v) {
  const aqui = busca ? v : v.filter((a) => (a.caminho || '') === caminho)
  const dentro = busca ? [] : dados.pastas.filter((p) => {
    const pai = p.includes('/') ? p.slice(0, p.lastIndexOf('/')) : ''
    return pai === caminho
  })
  const voltar = caminho
    ? `<p><button class="secundario" id="voltar">← ${escapar(caminho)}</button></p>` : ''
  const listaPastas = dentro.map((p) => `
    <tr class="linha pasta" data-pasta="${escapar(p)}">
      <td>📁 ${escapar(p.split('/').pop())}</td><td class="fraco">pasta</td><td></td><td></td>
    </tr>`).join('')
  return voltar + tabela(aqui, listaPastas)
}

function tabela (v, antes = '') {
  if (!v.length && !antes) return '<p class="vazio">Nada aqui ainda.</p>'
  const linhas = v.map((a) => `
    <tr class="linha" data-id="${a.id}">
      <td>${icone(a.tipo)} ${escapar(a.nome)} ${a.link ? '<span class="selo">· link</span>' : ''}</td>
      <td class="fraco">${humano(a.tamanho)}</td>
      <td class="fraco">${dia(a.criado)}</td>
      <td class="acoes">
        <button data-acao="link" data-id="${a.id}">Link</button>
        <button data-acao="salvar" data-id="${a.id}">Salvar</button>
        <button data-acao="apagar" data-id="${a.id}">Apagar</button>
      </td>
    </tr>`).join('')
  return `<table><thead><tr><th>Nome</th><th>Tamanho</th><th>Quando</th><th></th></tr></thead>
    <tbody>${antes}${linhas}</tbody></table>`
}

const icone = (t) =>
  t === 'video' ? '🎬' : t === 'imagem' ? '🖼️' : t === 'audio' ? '🎵' : '📄'

function telaFotos (v) {
  const midia = v.filter((a) => a.tipo === 'imagem' || a.tipo === 'video')
  if (!midia.length) return '<p class="vazio">Nenhuma foto ou video ainda.</p>'
  const porDia = {}
  for (const a of midia) (porDia[dia(a.criado)] ||= []).push(a)
  return Object.entries(porDia).map(([d, lista]) => `
    <h2>${d}</h2>
    <div class="grade">${lista.map((a) => `
      <div class="quadro" data-id="${a.id}">
        ${icone(a.tipo)}<div class="nome">${escapar(a.nome)}</div>
      </div>`).join('')}</div>`).join('')
}

function telaLinks (v) {
  const comLink = v.filter((a) => a.link)
  if (!comLink.length) {
    return '<p class="vazio">Nenhum link criado ainda. Use o botao Link na lista.</p>'
  }
  return `<p class="fraco">Quem tiver o link ve o arquivo, sem precisar de Telegram.</p>
    <table><tbody>${comLink.map((a) => `
      <tr class="linha">
        <td>${icone(a.tipo)} ${escapar(a.nome)}</td>
        <td class="fraco" style="max-width:420px;overflow:hidden;text-overflow:ellipsis">
          ${escapar(a.link)}</td>
        <td class="acoes">
          <button data-acao="copiar" data-id="${a.id}">Copiar</button>
          <button data-acao="navegador" data-id="${a.id}">Abrir</button>
        </td>
      </tr>`).join('')}</tbody></table>`
}

function telaPerfil (v) {
  const total = v.reduce((s, a) => s + a.tamanho, 0)
  return `
    <div class="cartao" style="max-width:420px">
      <h2 style="margin-top:0">Minha conta</h2>
      <p>Arquivos: <b>${v.length}</b></p>
      <p>Guardado: <b>${humano(total)}</b></p>
      <p>Espaco: <b>sem limite</b></p>
      <p class="fraco">Tudo mora nas Mensagens Salvas da sua conta do Telegram.</p>
      <button class="secundario" id="btn-sair">Sair da conta</button>
    </div>`
}

// ---------- acoes ----------

function ligarEventos () {
  const voltar = $('#voltar')
  if (voltar) voltar.onclick = () => {
    caminho = caminho.includes('/') ? caminho.slice(0, caminho.lastIndexOf('/')) : ''
    desenhar()
  }
  const sair = $('#btn-sair')
  if (sair) sair.onclick = async () => {
    if (confirm('Sair da conta neste computador?')) await chamar(cb.sair)
  }

  document.querySelectorAll('tr.pasta').forEach((tr) => {
    tr.onclick = () => { caminho = tr.dataset.pasta; desenhar() }
  })

  document.querySelectorAll('[data-acao]').forEach((b) => {
    b.onclick = async (ev) => {
      ev.stopPropagation()
      const id = b.dataset.id
      try {
        if (b.dataset.acao === 'link') {
          b.textContent = '...'
          const url = await chamar(cb.link, id)
          await navigator.clipboard.writeText(url)
          alert('Link criado e copiado:\n\n' + url)
          recarregar()
        } else if (b.dataset.acao === 'salvar') {
          const onde = await chamar(cb.salvarComo, id)
          if (onde) alert('Salvo em:\n' + onde)
        } else if (b.dataset.acao === 'apagar') {
          const a = dados.arquivos.find((x) => x.id === id)
          if (confirm('Apagar ' + a.nome + '? Sai tambem do Telegram, sem volta.')) {
            await chamar(cb.apagar, id)
            recarregar()
          }
        } else if (b.dataset.acao === 'copiar') {
          const a = dados.arquivos.find((x) => x.id === id)
          await navigator.clipboard.writeText(a.link)
          b.textContent = 'Copiado'
        } else if (b.dataset.acao === 'navegador') {
          const a = dados.arquivos.find((x) => x.id === id)
          await chamar(cb.abrirFora, a.link)
        }
      } catch (e) {
        alert(e.message)
      } finally {
        if (b.dataset.acao === 'link') b.textContent = 'Link'
      }
    }
  })

  const abrir = async (id) => {
    const a = dados.arquivos.find((x) => x.id === id)
    if (!a) return
    try {
      const endereco = await chamar(cb.abrir, id)
      const palco = $('#palco')
      palco.innerHTML = a.tipo === 'video' || a.tipo === 'audio'
        ? `<video src="${endereco}" controls autoplay></video>`
        : a.tipo === 'imagem'
          ? `<img src="${endereco}">`
          : `<p class="fraco">Este tipo de arquivo abre fora: use Salvar.</p>`
      $('#visor').classList.remove('oculto')
    } catch (e) { alert(e.message) }
  }

  document.querySelectorAll('tr.linha[data-id]').forEach((tr) => {
    tr.onclick = () => abrir(tr.dataset.id)
  })
  document.querySelectorAll('.quadro[data-id]').forEach((q) => {
    q.onclick = () => abrir(q.dataset.id)
  })
}

$('#fechar-visor').onclick = () => {
  $('#palco').innerHTML = ''
  $('#visor').classList.add('oculto')
}
document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') $('#fechar-visor').click()
})

// ---------- arrastar e soltar ----------

let arrastando = 0
window.addEventListener('dragenter', (e) => {
  e.preventDefault(); arrastando++; $('#solta').classList.remove('oculto')
})
window.addEventListener('dragover', (e) => e.preventDefault())
window.addEventListener('dragleave', () => {
  if (--arrastando <= 0) { arrastando = 0; $('#solta').classList.add('oculto') }
})
window.addEventListener('drop', async (e) => {
  e.preventDefault(); arrastando = 0; $('#solta').classList.add('oculto')
  const caminhos = [...e.dataTransfer.files].map((f) => f.path).filter(Boolean)
  if (caminhos.length) chamar(cb.guardar, caminhos, caminho).catch((x) => alert(x.message))
})

// ---------- avisos do outro lado ----------

cb.aoPorta(mostrarPorta)
cb.aoMudar(() => recarregar())
cb.aoTarefa((t) => {
  const caixa = $('#tarefa')
  if (!t) { caixa.classList.add('oculto'); return }
  caixa.classList.remove('oculto')
  caixa.textContent = t.estado + ': ' + t.nome
})
cb.aoAndamento((a) => {
  const caixa = $('#tarefa')
  if (caixa.classList.contains('oculto') || !a.total) return
  const pc = Math.round((a.feito / a.total) * 100)
  caixa.textContent = a.tipo + ' ' + pc + '%'
})

chamar(cb.estado).then(mostrarPorta)
