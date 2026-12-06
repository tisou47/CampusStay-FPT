// Flow 2 (plan Q4): Staff checks a student out at the desk: final meters, room condition, settlement summary read
// aloud, complete. Demo stage C (turnover week); se210004 leaves at the end of Term (scenario D11).
import { test, expect } from '@playwright/test'
import { resetDemo, signIn } from './support.js'

test('Staff checks a student out at the desk with the final readings and the settlement', async ({ page, request }) => {
  await resetDemo(request, 'C')
  await signIn(page, 'staffa01@fpt.edu.vn')
  // Outside a planned shift every change asks once; accept it whenever it appears.
  page.on('dialog', (d) => d.accept())
  const shift = page.getByRole('dialog', { name: /Outside your shift|Not your assigned work/ })

  await page.goto('/staff/check-out')
  await page.getByRole('searchbox', { name: 'Search' }).fill('SE210004')
  await page.getByRole('row', { name: /SE210004/ }).click()

  // A little above the Room's last readings, which the screen shows.
  const previous = async (unit) => Number((await page.getByText(new RegExp(`^Previous reading: [0-9,.]+ ${unit}`)).first().innerText()).match(/: ([0-9,]+)/)[1].replaceAll(',', ''))
  await page.getByLabel('Electricity (kWh)').fill(String((await previous('kWh')) + 20))
  await page.getByLabel('Water (m³)').fill(String((await previous('m³')) + 2))
  await page.getByRole('radio', { name: 'Bed, mattress and locker in good condition' }).check()
  await page.getByRole('button', { name: "Check out on the student's behalf" }).click()
  const summary = page.getByRole('dialog', { name: /Settlement summary/ })
  // The shift question (when shown) arrives after the click's request: wait for whichever comes first.
  await expect(summary.or(shift)).toBeVisible()
  if (await shift.isVisible()) await shift.getByRole('button', { name: 'Confirm and continue' }).click()
  await expect(summary).toBeVisible()
  await expect(summary.getByText('Utility deposit held')).toBeVisible()
  await summary.getByRole('button', { name: 'Confirm and complete' }).click()
  const done = page.getByText(/checked out/).first()
  await expect(done.or(shift)).toBeVisible()
  if (await shift.isVisible()) await shift.getByRole('button', { name: 'Confirm and continue' }).click()
  await expect(done).toBeVisible()
  await page.getByRole('button', { name: 'Check-out list' }).click()
  await page.getByRole('tab', { name: /Checked out/ }).click()
  await expect(page.getByRole('row', { name: /SE210004/ })).toBeVisible()
})
