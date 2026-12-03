// Flow 5: the University's list of leavers names a resident: resolving it "Not enrolled" ends the stay. Demo stage C.
import { test, expect } from '@playwright/test'
import { resetDemo, signIn } from './support.js'

test('a resident on the list of leavers is resolved Not enrolled and gets a termination', async ({ page, request }) => {
  await resetDemo(request, 'C')
  await signIn(page, 'manager01@fpt.edu.vn')
  await page.goto('/manager/reconciliation')
  await page.getByRole('combobox', { name: 'Term', exact: true }).selectOption({ label: 'Fall 2026' })
  await expect(page.getByRole('heading', { name: 'Upload a list for Fall 2026' })).toBeVisible()
  await page.getByRole('radio', { name: 'List of leavers' }).check()
  await page.locator('input[type="file"]').setInputFiles({
    name: 'leavers.csv', mimeType: 'text/csv', buffer: Buffer.from('student code,full name,reason\nSE210004,,Withdrawn\n'),
  })
  const row = page.getByRole('row', { name: /SE210004/ })
  await row.getByRole('button', { name: 'Resolve' }).click()
  const dialog = page.getByRole('dialog', { name: 'Resolve SE210004' })
  await dialog.getByLabel('Note (audited)').fill('Confirmed by the Academic Affairs office.')
  await dialog.getByRole('button', { name: 'Resolve' }).click()
  await expect(dialog).toBeHidden()
  await expect(row).toContainText('Not enrolled')

  await page.goto('/manager/terminations')
  await expect(page.getByRole('row', { name: /SE210004/ })).toContainText('Not enrolled')
})
