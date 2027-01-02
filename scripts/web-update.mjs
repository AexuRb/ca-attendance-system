// 本机使用。私钥不进入项目、服务器或更新包。
import { createHash, generateKeyPairSync, sign } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync, realpathSync } from 'node:fs'
import { createRequire } from 'node:module'
import { resolve, sep } from 'node:path'
import { homedir } from 'node:os'
const repo = resolve(import.meta.dirname, '..')
const { zipSync } = createRequire(resolve(repo, 'frontend/package.json'))('fflate')
const keys = resolve(process.env.CA_WEB_SIGNING_DIR || resolve(homedir(), '.local/share/ca-web-signing'))
const [command, version, notes] = process.argv.slice(2)
const save = (name, data) => writeFileSync(name, data, {flag:'wx', mode:0o600})
function checkKeys() {
  if (realpathSync(keys) === repo || realpathSync(keys).startsWith(repo + sep)) throw Error('签名密钥必须放在项目目录之外')
}
if (command === 'init') {
  mkdirSync(keys, {recursive:true, mode:0o700})
  checkKeys()
  if (['private.pem', 'public.pem'].some(file => existsSync(resolve(keys, file)))) throw Error('签名密钥已存在，请核对目录')
  const {publicKey, privateKey} = generateKeyPairSync('ed25519')
  save(resolve(keys, 'private.pem'), privateKey.export({format:'pem', type:'pkcs8'}))
  save(resolve(keys, 'public.pem'), publicKey.export({format:'pem', type:'spki'}))
  console.log('仅将 public.pem 用于服务器验签。')
} else if (command === 'pack' && /^4\.0\.(0|[1-9]\d{0,5})$/.test(version) && notes?.trim() && notes.length <= 2000) {
  checkKeys()
  const root = resolve(repo,'backend/target/web-resources/ca-web')
  const files = {}
  const hashes = {}
  const paths = ['index.html']
  for (const folder of ['assets','brand']) {
    for (const file of readdirSync(resolve(root,folder),{withFileTypes:true})) {
      if (!file.isFile() || !/^[\w-][\w.-]{0,150}\.(js|css|png|svg|webp|woff2)$/.test(file.name) || file.name.includes('..')) {
        throw Error('构建目录含不支持的资源')
      }
      paths.push(folder+'/'+file.name)
    }
  }
  for (const path of paths.sort()) {
    if (realpathSync(resolve(root,path)) !== resolve(root,path)) throw Error('不支持符号链接')
    files[path] = readFileSync(resolve(root,path))
    hashes[path] = createHash('sha256').update(files[path]).digest('hex')
  }
  const manifest = Buffer.from(JSON.stringify({contract:'ca-web-4.0-1',version,notes,files:hashes}))
  files['manifest.json'] = manifest
  files['manifest.sig'] = sign(null, manifest, readFileSync(resolve(keys,'private.pem')))
  const zip = zipSync(files)
  if (zip.length > 8388608 || Object.keys(files).length > 256 ||
      Object.values(files).reduce((sum,f) => sum + f.length, 0) > 16777216) throw Error('更新包超限')
  const dest = resolve(repo, 'backend/target/ca-web-'+version+'.zip')
  save(dest,zip)
  console.log(dest)
} else {
  throw Error('使用 init 初始化本机签名密钥，或在 Web 构建后运行 pack 4.0.x "更新说明"')
}
