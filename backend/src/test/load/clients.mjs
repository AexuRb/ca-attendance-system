// 仅供 mixed.py 启动。向本机测试服务显式传递 Cookie，浏览器 HTTPS 行为另行验收。
import assert from 'node:assert/strict'
import { writeFileSync } from 'node:fs'

const base = 'http://127.0.0.1:8080/api/'
const origin = 'https://ca.example'
const period = process.env.RANGE
const initialPassword = process.env.INITIAL_ADMIN_PASSWORD
assert.equal(process.cwd(), process.env.APP_ROOT)
assert.equal(process.env.APP_WEB_ORIGIN, origin)
assert(initialPassword && period)

async function request(path, body, auth, method = 'POST') {
  const response = await fetch(base + path, {
    method, headers: { ...auth, 'content-type': 'application/json', origin },
    body: body === undefined ? undefined : JSON.stringify(body)
  })
  if (response.status !== 200) throw Error(path + ' HTTP ' + response.status)
  return response
}

async function api(...args) {
  const response = await request(...args)
  return response.headers.get('content-type')?.includes('json') ? response.json() : response.text()
}

async function login(password, studentNo = process.env.INITIAL_ADMIN_ACCOUNT) {
  const response = await request('auth/login', { studentNo, password })
  const cookie = response.headers.get('set-cookie').split(';')[0]
  return { cookie, 'X-Session-Version': (await response.json()).sessionVersion }
}

const newPassword = crypto.randomUUID()
await api('auth/change-password', {oldPassword: initialPassword, newPassword}, await login(initialPassword))
const admin = await login(newPassword)
const get = (path, auth = admin) => api(path, undefined, auth, 'GET')

async function station(index) {
  const keys = await crypto.subtle.generateKey({name: 'ECDSA', namedCurve: 'P-256'}, false, ['sign','verify'])
  const publicKey = Buffer.from(await crypto.subtle.exportKey('spki', keys.publicKey)).toString('base64url')
  const {deviceId, code} = await api('kiosk/pair', {description: '值班', publicKey})
  const device = await api('devices', {deviceId, code, name: '测试' + index}, admin)
  const task = await api('devices/' + deviceId + '/task',
    {revision: device.revision, mode: 'DUTY', paused: false}, admin, 'PUT')

  async function run(command) {
    const {nonce, expiresAt} = await api('kiosk/challenge', {deviceId})
    const payload = JSON.stringify({...command, revision: task.revision})
    const material = [origin, deviceId, nonce, expiresAt, payload].join('\n')
    const bytes = await crypto.subtle.sign({name: 'ECDSA', hash: 'SHA-256'},
      keys.privateKey, new TextEncoder().encode(material))
    return api('kiosk/execute', {deviceId, nonce, payload, signature: Buffer.from(bytes).toString('base64url')})
  }

  const {lease} = await run({op: 'ACQUIRE'})
  return async function checkIn(round) {
    const query = String(81000000 + index * 10 + round)
    const [found] = await run({op: 'LOOKUP', lease, query})
    assert.equal(found.action, 'CHECK_IN')
    const cmd = {op: 'SUBMIT', lease, action: found.action, selection: found.selection, requestId: crypto.randomUUID()}
    const row = await run(cmd)
    assert.equal(row.status, 'PENDING')
    assert.deepEqual(await run(cmd), row)
  }
}

const machines = [await station(0), await station(1)]
const users = [admin]
for (const i of [520, 521, 500, 501, 502, 101, 102, 103, 104]) {
  users.push(await login(initialPassword, String(81000000 + i)))
}

const measures = {}
let peak = 0
let minSpace = Infinity
async function job(key, fn) {
  const t = performance.now()
  const result = await fn()
  const times = measures[key] ??= []
  times.push(performance.now() - t)
  return result
}

async function metrics() {
  const m = await get('maintenance/runtime')
  peak = Math.max(m.heapUsed, peak)
  minSpace = Math.min(m.diskAvailable, minSpace)
  return m
}

async function detail(user) {
  const response = await request('exports/excel', {
    source: 'attendance',
    fields: ['dutyDate', 'studentNo', 'name', 'checkInTime', 'checkOutTime', 'validHours', 'source'],
    filters: {...Object.fromEntries(new URLSearchParams(period)), effectiveStatus: 'VALID'}
  }, user)
  assert.equal(response.headers.get('X-Export-Row-Count'), '30000')
  writeFileSync('detail.xlsx', Buffer.from(await response.arrayBuffer()))
}

async function download(user, index) {
  const response = await request('stats/export' + period, undefined, user, 'GET')
  writeFileSync('stats' + index + '.xlsx', Buffer.from(await response.arrayBuffer()))
}

async function stats(user) {
  const rows = await get('stats/summary' + period, user)
  assert.equal(rows.length, 500)
  assert.equal(rows.reduce((sum, row) => sum + row.attendanceHours, 0), 60000)
}

function access(user, index, round) {
  switch (index) {
    case 0: return round % 4 === 0 ? job('backup', () => api('maintenance/backups', undefined, user))
      : job('metrics', metrics)
    case 1: return round % 2 === 0 ? job('xlsx', () => download(user, round))
      : job('members', () => get('users/page', user))
    case 2: return round === 0 ? job('detail30K', () => detail(user))
      : job('records', () => get('attendance/page' + period, user))
    case 3: return job('stats', () => stats(user))
    case 4: return job('dashboard', () => get('stats/dashboard', user))
    case 5: return job('review', () => get('attendance/reviews/pending', user))
    default: return job('personal', () => get(round % 2 ? 'me/home' : 'attendance/me' + period, user))
  }
}

const before = await metrics()
const start = performance.now()
for (let i = 0; i < 6; i++) {
  await Promise.all([
    ...machines.map(machine => job('lookupSubmitRetry', () => machine(i))),
    ...users.map((user, index) => access(user, index, i))
  ])
}
const elapsed = performance.now() - start
const after = await metrics()
for (const [name, values] of Object.entries(measures)) {
  values.sort((a, b) => a - b)
  const percentiles = [.5, .95, 1].map(f => Math.round(values[Math.ceil(f * values.length) - 1]))
  console.log(name, values.length, 'p50,p95,max ms', ...percentiles)
}
console.log('elapsed(ms)', Math.round(elapsed), 'online', after.onlineUsers, 'heap sampled peak', peak,
  'disk delta', before.diskAvailable - minSpace, 'DB+WAL', before.databaseBytes + before.walBytes,
  after.databaseBytes + after.walBytes, 'backup bytes', after.backupBytes, after.gate, after.pool)
assert.equal(after.onlineUsers, 10)
assert.equal(after.gate.timeouts, 0)
assert.equal(after.backupCount, 2)
assert(after.pool.acquired > 0)
assert.equal(after.pool.timeouts, 0)
