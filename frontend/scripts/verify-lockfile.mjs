import fs from 'node:fs'
import path from 'node:path'
import process from 'node:process'

const root = path.resolve(import.meta.dirname, '..')
const manifest = JSON.parse(fs.readFileSync(path.join(root, 'package.json'), 'utf8'))
const lock = JSON.parse(fs.readFileSync(path.join(root, 'package-lock.json'), 'utf8'))

const failures = []
const fail = message => failures.push(message)
if (lock.lockfileVersion !== 3) fail(`expected lockfileVersion 3, got ${lock.lockfileVersion}`)
const packages = lock.packages ?? {}
const rootLock = packages[''] ?? {}
for (const section of ['dependencies', 'devDependencies']) {
  const expected = manifest[section] ?? {}
  const actual = rootLock[section] ?? {}
  if (JSON.stringify(expected) !== JSON.stringify(actual)) fail(`${section} differs from package.json`)
}

function packageNameAt(location) {
  return location.split('node_modules/').at(-1)
}

function dependencyLocation(fromLocation, name) {
  const segments = fromLocation ? fromLocation.split('/') : []
  while (segments.length) {
    const candidate = [...segments, 'node_modules', name].join('/')
    if (packages[candidate]) return candidate
    const nodeModulesIndex = segments.lastIndexOf('node_modules')
    if (nodeModulesIndex < 0) break
    segments.splice(Math.max(0, nodeModulesIndex - 1))
  }
  const rootCandidate = `node_modules/${name}`
  return packages[rootCandidate] ? rootCandidate : null
}

for (const [location, entry] of Object.entries(packages)) {
  if (!location) continue
  if (typeof entry.version !== 'string' || !entry.version) {
    fail(`${location} has no exact version`)
    continue
  }
  if (typeof entry.resolved !== 'string' || !entry.resolved.startsWith('https://registry.npmjs.org/')) {
    fail(`${location} has an untrusted or missing resolved URL`)
  } else {
    const name = packageNameAt(location)
    const baseName = name.includes('/') ? name.slice(name.lastIndexOf('/') + 1) : name
    const expectedSuffix = `/${name}/-/${baseName}-${entry.version}.tgz`
    let pathname = ''
    try { pathname = decodeURIComponent(new URL(entry.resolved).pathname) } catch { /* reported below */ }
    if (!pathname.endsWith(expectedSuffix)) fail(`${location} resolved URL does not match ${name}@${entry.version}`)
  }
  if (typeof entry.integrity !== 'string' || !entry.integrity.startsWith('sha512-')) {
    fail(`${location} has no SHA-512 integrity`)
  } else {
    const digest = entry.integrity.slice('sha512-'.length)
    if (!/^[A-Za-z0-9+/]+={0,2}$/.test(digest) || Buffer.from(digest, 'base64').length !== 64) {
      fail(`${location} has a malformed SHA-512 integrity value`)
    }
  }
  for (const section of ['dependencies', 'optionalDependencies']) {
    for (const dependency of Object.keys(entry[section] ?? {})) {
      if (!dependencyLocation(location, dependency)) fail(`${location} references missing ${section} package ${dependency}`)
    }
  }
}
const serialized = JSON.stringify(lock)
if (serialized.includes('react-leaflet') || serialized.includes('@react-leaflet/core')) fail('removed React-Leaflet dependency is still present')

if (failures.length) {
  failures.forEach(message => console.error(`lockfile: ${message}`))
  process.exit(1)
}
console.log(`lockfile: PASS (${Object.keys(packages).length - 1} verified package entries)`)
