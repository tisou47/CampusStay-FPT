// The session is an HttpOnly cookie (ADR-32): scripts never hold the token, and two tabs keep two accounts.
import { test, expect } from '@playwright/test'
import { signIn } from './support.js'

const stored = (page) => page.evaluate(() => sessionStorage.getItem('campusstay-session') ?? localStorage.getItem('campusstay-session'))

test('the token stays out of the page, per tab, until signing out', async ({ context, page: staff }) => {
  await signIn(staff, 'staffa01@fpt.edu.vn', { remember: false })
  expect(JSON.parse(await stored(staff))).not.toHaveProperty('token')
  const manager = await context.newPage()
  await signIn(manager, 'manager01@fpt.edu.vn', { remember: false })
  const cookies = (await context.cookies()).filter((c) => c.name.startsWith('cs_session_'))
  expect(cookies).toHaveLength(2)
  expect(cookies.every((c) => c.httpOnly && c.secure)).toBe(true)

  await staff.reload()
  await expect(staff).toHaveURL(/\/staff/)
  await expect(staff.getByRole('heading', { level: 1 })).toBeVisible()
  await manager.reload() // the account's language took over at sign-in; a reload is English again
  await manager.getByRole('button', { name: 'Account' }).click()
  await manager.getByRole('button', { name: 'Sign out' }).or(manager.getByRole('menuitem', { name: 'Sign out' })).first().click()
  await expect(manager).toHaveURL(/\/signin/)
  expect((await context.cookies()).filter((c) => c.name.startsWith('cs_session_'))).toHaveLength(1)
})

test('a browser that refuses the cookie keeps working with the token', async ({ page }) => {
  // The check of the cookie, right after signing in.
  await page.route('**/api/auth/me', (route) => route.fulfill({ status: 401, json: {} }), { times: 1 })
  await signIn(page, 'staffa01@fpt.edu.vn')
  expect(JSON.parse(await stored(page))).toHaveProperty('token')
  await page.reload()
  await expect(page).toHaveURL(/\/staff/)
})
