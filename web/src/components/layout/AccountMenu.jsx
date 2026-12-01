import { useState } from 'react'
import { useNavigate } from 'react-router'
import { KeyRound, LogOut, User } from 'lucide-react'
import { useSession } from '@/app/session'
import { Avatar } from '@/components/ui/Display'
import { MenuItem, Popover } from '@/components/ui/Popover'
import { t } from '@/i18n'
import { cx } from '@/lib/cx'
import { ChangePasswordDialog } from './ChangePasswordDialog'
import { LanguageSwitch } from './LanguageSwitch'

/**
 * The signed-in person on every band (student web and phone, back office): only the avatar shows; its menu holds
 * who is signed in, the VI | EN switch, My profile, Change password and Sign out. One menu, so every portal keeps
 * the same few things on the band (user decision 01/12/2026).
 * @param profileTo the role's My profile page
 * @param subtitle the second line under the name (student code, job title)
 * @param note an optional third line (the student's Term)
 */
export function AccountMenu({ profileTo, subtitle, note, className }) {
  const navigate = useNavigate()
  const { user, signOut } = useSession()
  const [changingPassword, setChangingPassword] = useState(false)
  return (
    <>
      <ChangePasswordDialog open={changingPassword} onClose={() => setChangingPassword(false)} />
      <Popover
        width={240}
        trigger={({ toggle, props }) => (
          <button
            type="button"
            onClick={toggle}
            aria-label={t('Account')}
            className={cx('flex size-11 shrink-0 items-center justify-center rounded-full transition-colors hover:bg-band-hover', className)}
            {...props}
          >
            <Avatar name={user?.name} />
          </button>
        )}
      >
        {({ close }) => (
          <div className="flex flex-col py-1">
            {user && (
              <div className="border-b border-line px-3 pt-1.5 pb-2.5">
                <p className="text-base font-medium text-fg">{user.name}</p>
                {subtitle && <p className="truncate text-sm text-fg-tertiary">{subtitle}</p>}
                {note && <div className="mt-1 text-sm text-fg-secondary">{note}</div>}
              </div>
            )}
            <div className="flex items-center justify-between gap-3 border-b border-line px-3 py-2">
              <span className="text-sm text-fg-secondary">{t('Language')}</span>
              <LanguageSwitch size="sm" />
            </div>
            <MenuItem icon={User} onClick={() => { close(); navigate(profileTo) }}>
              {t('My profile')}
            </MenuItem>
            <MenuItem icon={KeyRound} onClick={() => { close(); setChangingPassword(true) }}>
              {t('Change password')}
            </MenuItem>
            <MenuItem
              icon={LogOut}
              danger
              onClick={async () => {
                close()
                await signOut()
                navigate('/signin')
              }}
            >
              {t('Sign out')}
            </MenuItem>
          </div>
        )}
      </Popover>
    </>
  )
}
