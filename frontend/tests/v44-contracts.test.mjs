import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'

const read = path => fs.readFileSync(new URL(`../${path}`, import.meta.url), 'utf8')

test('v44 centralizes public report access for REAL and activation-first TEST only', () => {
  const policy = read('../backend/src/main/java/com/snowops/service/PublicReportAccessPolicy.java')
  const report = read('../backend/src/main/java/com/snowops/service/ReportService.java')
  const publicView = read('../backend/src/main/java/com/snowops/service/PublicViewService.java')
  assert.match(policy, /WorkSessionMode\.REAL/)
  assert.match(policy, /isActivationFirstSession/)
  assert.match(report, /allowsPublicSessionUrl/)
  assert.match(report, /adminAction\("Открыть результат"/)
  assert.match(publicView, /allowsPublicSessionUrl/)
})

test('v44 frontend never synthesizes a session public URL', () => {
  const share = read('src/publicShare.ts')
  const home = read('src/pages/SettlementHomePage.tsx')
  const activation = read('src/pages/FirstSnowfallPage.tsx')
  assert.doesNotMatch(share, /`\/p\/\$\{publicSlug\}\/session\/\$\{sessionId\}`/)
  assert.match(share, /publicUrl: string/)
  assert.match(home, /latestPublicUrl/)
  assert.match(home, /publicUrl/)
  assert.doesNotMatch(home, /href=\{`\/p\/\$\{settlement\.publicSlug\}\/session\/\$\{latest\.id\}`\}/)
  assert.match(activation, /publicReportUrl/)
  assert.doesNotMatch(activation, /href=\{`\/p\/\$\{settlement\.publicSlug\}\/session\/\$\{session\.id\}`\}/)
})
