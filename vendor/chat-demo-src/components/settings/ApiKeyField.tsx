import { useState } from 'react'
import { IconEditOutline16 } from '../base/icons.js'
import { useSettings } from '../../services/settings.js'
import { useIsMobile } from '../../app/viewport.js'
import { IconButton } from '../base/IconButton.js'
import { useApiKeyForm } from './useApiKeyForm.js'
import { useTranslate } from '../../i18n/index.js'
import styles from './Settings.module.css'
import { isLocalGatewayMode } from '../../../../web/src/shared/local-gateway.js'

export const useApiKeyEditor = () => {
  const apiKey = useSettings((state) => state.apiKey)
  const [editing, setEditing] = useState(false)
  const form = useApiKeyForm(() => setEditing(false))
  return { apiKey, editing, setEditing, form, showInput: !apiKey || editing }
}

type ApiKeyEditor = ReturnType<typeof useApiKeyEditor>

export const ApiKeyField = ({ editor }: { editor: ApiKeyEditor }) => {
  const t = useTranslate()
  const isMobile = useIsMobile()
  const { apiKey, editing, setEditing, form, showInput } = editor
  if (isLocalGatewayMode()) return null
  return (
    <div className={styles.cell}>
      <div className={styles.apiKey}>
        <div className={styles.label}>{t('apiKeyStart')}</div>
        {apiKey && !editing ? (
          <div className={styles.apiKeySaved}>
            <span className={styles.apiKeyMask}>{'*'.repeat(apiKey.length)}</span>
            <IconButton tone="primary" icon={<IconEditOutline16 />} tooltip={t('apiKeyEdit')} onClick={() => setEditing(true)} />
          </div>
        ) : (
          <div className={styles.apiKeyInput}>
            <input type="password" placeholder={t('apiKeyPlaceholder')} autoComplete="off" spellCheck={false}
              autoFocus={editing} value={form.value} onChange={(event) => form.setValue(event.target.value)}
              onKeyDown={(event) => { if (event.key === 'Enter' && !event.nativeEvent.isComposing) void form.submit() }}
              onBlur={() => { if (apiKey && !form.value.trim()) setEditing(false) }} />
            {!isMobile && form.value.trim() ? <>
              <span className={styles.divider} />
              <button type="button" className={styles.confirm} disabled={form.verifying}
                onMouseDown={(event) => event.preventDefault()} onClick={() => void form.submit()}>
                {form.verifying ? t('apiKeyVerifying') : t('confirm')}
              </button>
            </> : null}
          </div>
        )}
        {showInput && form.error ? <div className={styles.error}>{form.error}</div> : null}
      </div>
    </div>
  )
}

export const ApiKeyConfirm = ({ editor: { showInput, form } }: { editor: ApiKeyEditor }) => {
  const t = useTranslate()
  if (isLocalGatewayMode()) return null
  return showInput && form.value.trim() ? (
    <button type="button" className={styles.mobileConfirm} disabled={form.verifying}
      onMouseDown={(event) => event.preventDefault()} onClick={() => void form.submit()}>
      {form.verifying ? t('apiKeyVerifying') : t('confirm')}
    </button>
  ) : null
}
