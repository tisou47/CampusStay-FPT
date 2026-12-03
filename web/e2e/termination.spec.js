// Flow 4: a Manager ends a resident's stay, the student is told, the Manager cancels it. Demo stage C.
import { test, expect } from '@playwright/test'
import { resetDemo, signIn } from './support.js'

test('Manager terminates a stay → the student is told → the Manager cancels it', async ({ browser, request }) => {
  await resetDemo(request, 'C')
  const manager = await (await browser.newContext()).newPage()
  await signIn(manager, 'manager01@fpt.edu.vn')
  await manager.goto('/manager/terminations')
  await manager.getByRole('button', { name: 'Terminate a stay' }).click()
  const dialog = manager.getByRole('dialog', { name: 'Terminate a stay' })
  const send = dialog.getByRole('button', { name: 'Terminate and notify' })
  await dialog.getByLabel('Student code').fill('SE219999')
  await expect(dialog.getByText('No resident with this student code')).toBeVisible()
  await expect(send).toBeDisabled()
  await dialog.getByLabel('Student code').fill('SE210004')
  await dialog.getByLabel('Note shown to the student').fill('Broke the quiet hours rule three times.')
  await send.click()
  await expect(dialog).toBeHidden()
  const row = manager.getByRole('row', { name: /SE210004/ })
  await expect(row).toContainText('Notice sent')

  const student = await (await browser.newContext()).newPage()
  await signIn(student, 'se210004@fpt.edu.vn')
  await student.goto('/student/notifications')
  await expect(student.getByText(/Your stay is terminated/).first()).toBeVisible()
  await student.goto('/student/room') // the reason is not in the notification
  await expect(student.getByText('Broke the quiet hours rule three times.').first()).toBeVisible()

  await row.getByRole('button', { name: 'Cancel' }).click()
  const cancel = manager.getByRole('dialog', { name: /Cancel the termination/ })
  await cancel.getByLabel('Why is it cancelled?').fill('The report was about another Room.')
  await cancel.getByRole('button', { name: 'Cancel termination' }).click()
  await expect(cancel).toBeHidden()
  await expect(row).toContainText('Cancelled')
})
