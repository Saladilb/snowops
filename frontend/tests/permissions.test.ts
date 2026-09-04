import test from 'node:test'
import assert from 'node:assert/strict'
import { canManageSettlement, isSystemAdmin } from '../src/permissions.ts'
import type { AuthUser, Settlement } from '../src/types.ts'

const settlement: Settlement = {
  id: 'settlement-1',
  organizationId: 'org-1',
  name: 'Посёлок',
  timezone: 'Europe/Moscow',
  mapCenterLat: 55,
  mapCenterLon: 49,
  mapZoom: 14,
  publicSlug: 'village',
  publicEnabled: true,
  gpsRetentionDays: 30,
  reportRetentionDays: 365,
  evidenceRetentionHours: 168,
  roadSegmentsCount: 10,
  workSessionsCount: 2,
}

function user(overrides: Partial<AuthUser>): AuthUser {
  return { username: 'tester', roles: [], memberships: [], ...overrides }
}

test('system administrator can manage every settlement', () => {
  const current = user({ roles: ['SYSTEM_ADMIN'] })
  assert.equal(isSystemAdmin(current), true)
  assert.equal(canManageSettlement(current, settlement), true)
})

test('organization administrator can manage only own organization', () => {
  const current = user({ memberships: [{ id: 'm1', organizationId: 'org-1', role: 'ORG_ADMIN', active: true }] })
  assert.equal(canManageSettlement(current, settlement), true)
  assert.equal(canManageSettlement(current, { ...settlement, organizationId: 'org-2' }), false)
})

test('settlement administrator can manage only own settlement', () => {
  const current = user({ memberships: [{ id: 'm1', settlementId: 'settlement-1', role: 'SETTLEMENT_ADMIN', active: true }] })
  assert.equal(canManageSettlement(current, settlement), true)
  assert.equal(canManageSettlement(current, { ...settlement, id: 'settlement-2' }), false)
})

test('viewer and inactive memberships stay read-only', () => {
  const viewer = user({ memberships: [{ id: 'm1', settlementId: 'settlement-1', role: 'SETTLEMENT_VIEWER', active: true }] })
  const inactiveAdmin = user({ memberships: [{ id: 'm2', settlementId: 'settlement-1', role: 'SETTLEMENT_ADMIN', active: false }] })
  assert.equal(canManageSettlement(viewer, settlement), false)
  assert.equal(canManageSettlement(inactiveAdmin, settlement), false)
})
