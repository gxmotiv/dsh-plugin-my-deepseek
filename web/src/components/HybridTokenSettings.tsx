import { useEffect, useState, type CSSProperties } from 'react'
import { hybridAuthPlugin, type GitHubDeviceStart, type HybridTokenStatus } from '../shared/hybrid-auth-plugin.js'

const box: CSSProperties = {
  marginTop: 12, padding: 14, border: '1px solid var(--dsc-border, #7775)',
  borderRadius: 12, display: 'grid', gap: 10,
}
const field: CSSProperties = {
  width: '100%', boxSizing: 'border-box', padding: 10, borderRadius: 8,
  border: '1px solid var(--dsc-border, #7777)', background: 'var(--dsc-bg, transparent)',
  color: 'inherit', font: 'inherit',
}
const action: CSSProperties = {
  padding: '9px 12px', borderRadius: 8, border: '1px solid var(--dsc-border, #7777)',
  background: 'var(--dsc-button-bg, transparent)', color: 'inherit', font: 'inherit',
}

export const HybridTokenSettings = () => {
  const plugin = hybridAuthPlugin()
  const [status, setStatus] = useState<HybridTokenStatus | null>(null)
  const [token, setToken] = useState('')
  const [clientId, setClientId] = useState('Ov23liDRMOlzQkTqn5ru')
  const [passphrase, setPassphrase] = useState('')
  const [githubConnected, setGithubConnected] = useState(false)
  const [device, setDevice] = useState<GitHubDeviceStart | null>(null)
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    if (!plugin) return
    void plugin.getDeepSeekTokenStatus().then(setStatus).catch((e) => setMessage(String(e)))
    void plugin.getGitHubStatus().then((s) => setGithubConnected(s.connected)).catch(() => undefined)
  }, [])

  useEffect(() => {
    if (!plugin || !device) return
    let cancelled = false
    let timer: ReturnType<typeof setTimeout>
    const poll = async () => {
      try {
        const result = await plugin.pollGitHubDeviceFlow()
        if (cancelled) return
        if (result.status === 'authorized') {
          setGithubConnected(true); setDevice(null); setMessage('GitHub connected.')
        } else if (result.status === 'pending' || result.status === 'slow_down') {
          setMessage('Waiting for GitHub authorization…')
          timer = setTimeout(poll, Math.max(5, result.interval) * 1000)
        } else {
          setDevice(null); setMessage(result.status === 'expired' ? 'Device code expired. Start again.' :
            result.status === 'denied' ? 'GitHub authorization was denied.' : `GitHub: ${result.error ?? result.status}`)
        }
      } catch (e) { if (!cancelled) { setDevice(null); setMessage(String(e)) } }
    }
    timer = setTimeout(poll, Math.max(5, device.interval) * 1000)
    return () => { cancelled = true; clearTimeout(timer) }
  }, [device])

  if (!plugin) return null

  const run = async (work: () => Promise<void>) => {
    setBusy(true); setMessage('')
    try { await work() } catch (e) { setMessage(e instanceof Error ? e.message : String(e)) }
    finally { setBusy(false) }
  }

  return (
    <details style={box}>
      <summary style={{ cursor: 'pointer', fontWeight: 600 }}>DeepSeek hybrid token & backup</summary>
      <div style={{ display: 'grid', gap: 8 }}>
        <div style={{ fontSize: 13, opacity: .8 }}>
          Local server credential: {status?.hasToken ? status.maskedToken : 'Not saved'}
          {status?.updatedAt ? ` · Updated ${new Date(status.updatedAt).toLocaleString()}` : ''}
        </div>
        <textarea
          style={{ ...field, minHeight: 88, resize: 'vertical' }}
          value={token}
          onChange={(e) => setToken(e.target.value)}
          placeholder="Paste chat.deepseek.com localStorage userToken"
          autoComplete="off"
          spellCheck={false}
        />
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
          <button style={action} disabled={busy || !token.trim()} onClick={() => void run(async () => {
            const result = await plugin.validateDeepSeekUserToken({ token: token.trim() })
            setMessage(result.valid ? 'DeepSeek token is valid.' : `Invalid token (${result.httpStatus || 'network'}): ${result.message}`)
          })}>Validate</button>
          <button style={action} disabled={busy || !token.trim()} onClick={() => void run(async () => {
            setStatus(await plugin.saveDeepSeekUserToken({ token: token.trim() }))
            setToken(''); setMessage('DeepSeek userToken saved in Android Keystore.')
          })}>Save / replace</button>
          <button style={action} disabled={busy || !status?.hasToken} onClick={() => void run(async () => {
            setStatus(await plugin.clearDeepSeekUserToken()); setMessage('DeepSeek userToken cleared.')
          })}>Clear</button>
        </div>
      </div>

      <div style={{ display: 'grid', gap: 8, borderTop: '1px solid var(--dsc-border, #7775)', paddingTop: 12 }}>
        <strong>GitHub encrypted backup</strong>
        {githubConnected ? <div style={{ fontSize: 13 }}>GitHub connected.</div> : <>
          <input style={field} value={clientId} onChange={(e) => setClientId(e.target.value)}
            placeholder="GitHub OAuth App client_id" autoComplete="off" />
          <button style={action} disabled={busy || !clientId.trim()} onClick={() => void run(async () => {
            const flow = await plugin.startGitHubDeviceFlow({ clientId: clientId.trim() })
            setDevice(flow); setMessage('Enter the code on GitHub to authorize read:user and gist.')
          })}>Connect GitHub</button>
        </>}
        {device ? <div style={{ display: 'grid', gap: 6 }}>
          <a href={device.verificationUri} target="_blank" rel="noreferrer">{device.verificationUri}</a>
          <strong style={{ fontSize: 24, letterSpacing: 2 }}>{device.userCode}</strong>
          <span style={{ fontSize: 12 }}>Authorization is checked automatically every {device.interval} seconds.</span>
        </div> : null}
        {githubConnected ? <button style={action} disabled={busy} onClick={() => void run(async () => {
          await plugin.disconnectGitHub(); setGithubConnected(false); setMessage('GitHub disconnected.')
        })}>Disconnect GitHub</button> : null}
        <input style={field} type="password" value={passphrase} onChange={(e) => setPassphrase(e.target.value)}
          placeholder="Backup password (12+ characters)" autoComplete="new-password" />
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
          <button style={action} disabled={busy || !githubConnected || !status?.hasToken || passphrase.length < 12}
            onClick={() => void run(async () => {
              const result = await plugin.backupDeepSeekToken({ passphrase })
              setMessage(`${result.message}. Gist: ${result.gistId}`)
            })}>Create / update encrypted backup</button>
          <button style={action} disabled={busy || !githubConnected || passphrase.length < 12}
            onClick={() => void run(async () => {
              const result = await plugin.restoreDeepSeekToken({ passphrase })
              setStatus(result); setMessage(result.message)
            })}>Restore backup</button>
        </div>
        <small style={{ opacity: .7 }}>
          Keep the backup password separately. It is not stored on this phone and is required to restore on another device.
        </small>
      </div>
      {message ? <div role="status" style={{ fontSize: 13, overflowWrap: 'anywhere' }}>{message}</div> : null}
    </details>
  )
}
