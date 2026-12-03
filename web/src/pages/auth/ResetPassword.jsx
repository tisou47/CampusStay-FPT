import { useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { writeSession } from '@/api/client'
import { api } from '@/api/endpoints'
import { useMutation, useQuery } from '@/api/hooks'
import { Alert } from '@/components/ui/Display'
import { PASSWORD_RULE, newPasswordErrors } from '@/lib/password'
import { Button } from '@/components/ui/Button'
import { AuthShell, BackToSignIn, CardTitle, LoginField, cardClasses, textLinkClasses } from './shared'
import { t } from '@/i18n'

// SCR-AUTH-03 Reset password (/reset-password?token=…, 30 minutes) and
// SCR-AUTH-04 Set password for an invited account (/set-password?token=…, 72 hours). Contract change A-03, C-13.
// POST /auth/password/reset { token, newPassword } → 204; every session of the user is signed out, so the
// browser forgets its own session too and the user signs in again with the new password.
// Errors: 400 LINK_INVALID (used or expired link), 400 WEAK_PASSWORD (shown under the new password).

const copy = {
  reset: {
    title: 'Choose a new password',
    intro: 'Your other devices are signed out when you save the new password.',
    button: 'Save new password',
    done: 'Your new password is saved. Sign in with your email and the new password.',
  },
  invite: {
    title: 'Set your password',
    intro: 'Welcome to CampusStay. Choose the password you will use to sign in with your email.',
    button: 'Set password',
    done: 'Your account is ready. Sign in with your email and the password you just set.',
  },
}

export default function ResetPassword({ mode = 'reset' }) {
  const text = copy[mode]
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const token = params.get('token')
  const [newPassword, setNewPassword] = useState('')
  const [confirm, setConfirm] = useState('')
  const [errors, setErrors] = useState({})

  // Check the link when the page opens, so a used or expired one says so before the form is filled (QA B30).
  const link = useQuery(['password-link', token], () => api.auth.checkLink({ token }), { enabled: Boolean(token) })
  const save = useMutation(() => api.auth.resetPassword({ token, newPassword }), {
    onSuccess: () => {
      writeSession(null)
      navigate('/signin', { replace: true, state: { notice: t(text.done) } })
    },
    onError: (err) => {
      if (err.code === 'WEAK_PASSWORD') setErrors({ newPassword: err.message })
    },
  })

  if (!token || link.error?.code === 'LINK_INVALID') {
    return (
      <AuthShell>
        <div className={cardClasses}>
          <CardTitle title={text.title} />
          <Alert type="error" title={token ? 'This link is invalid or has expired' : 'This link is incomplete'}>
            {token ? t('Each link works once and only for a short time. Ask for a new one.') : t('Open the link from your email again. If it still does not work, ask for a new one.')}
          </Alert>
          {mode === 'reset' ? (
            <Link to="/forgot-password" className={textLinkClasses}>
              {t('Send me a new link')}
            </Link>
          ) : (
            <p className="text-base text-fg-secondary">{t('Ask the dormitory office to send you a new invitation.')}</p>
          )}
          <BackToSignIn />
        </div>
      </AuthShell>
    )
  }

  const submit = (e) => {
    e.preventDefault()
    const found = newPasswordErrors(newPassword, confirm)
    setErrors(found)
    if (!Object.keys(found).length) save.run()
  }

  const linkInvalid = save.error?.code === 'LINK_INVALID'
  return (
    <AuthShell>
      <form onSubmit={submit} noValidate className={cardClasses}>
        <CardTitle title={text.title}>{text.intro}</CardTitle>
        {save.error && save.error.code !== 'WEAK_PASSWORD' && (
          <Alert type="error" title={linkInvalid ? 'This link no longer works' : 'Could not save the password'}>
            {save.error.message}
            {linkInvalid && mode === 'reset' && (
              <>
                {' '}
                <Link to="/forgot-password" className="font-semibold underline">
                  {t('Send me a new link')}
                </Link>
              </>
            )}
            {linkInvalid && mode === 'invite' && ` ${t('Ask the dormitory office to send you a new invitation.')}`}
          </Alert>
        )}
        <LoginField
          label="New password"
          type="password"
          autoComplete="new-password"
          value={newPassword}
          error={errors.newPassword}
          helper={PASSWORD_RULE}
          onChange={(e) => {
            setNewPassword(e.target.value)
            setErrors((f) => ({ ...f, newPassword: undefined }))
          }}
        />
        <LoginField
          label="Confirm new password"
          type="password"
          autoComplete="new-password"
          value={confirm}
          error={errors.confirm}
          onChange={(e) => {
            setConfirm(e.target.value)
            setErrors((f) => ({ ...f, confirm: undefined }))
          }}
        />
        <Button variant="primary" size="lg" block type="submit" disabled={save.pending} className="rounded-lg!">
          {save.pending ? t('Saving…') : t(text.button)}
        </Button>
        <BackToSignIn />
      </form>
    </AuthShell>
  )
}
