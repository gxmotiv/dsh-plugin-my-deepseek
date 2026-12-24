/** Standalone full-page mobile entry for Capacitor WebView and ArkWeb. */
import { createRoot } from 'react-dom/client'\nimport { useState } from 'react'\nimport { WorkspaceStudio } from '../components/WorkspaceStudio.js'
import { App } from '../../../vendor/chat-demo-src/app/App.js'
import { setupTheme } from '../../../vendor/chat-demo-src/app/theme.js'
import { ensureKatex } from '../../../vendor/chat-demo-src/services/markdown/katex.js'
import '../shared/account-bridge.js'
import { ExperienceNotice } from '../components/ExperienceNotice.js'
import { GatewayControls } from '../components/GatewayControls.js'
import '../../../vendor/chat-demo-src/app/theme.css'
import '../../../vendor/chat-demo-src/app/global.css'
import '../styles/mobile.css'

ensureKatex()
setupTheme()

const MobileShell = () => {
  const [tab, setTab] = useState<'chat' | 'workspace'>('chat')
  return (
    <div style={{ display: 'flex', flexDirection: 'column', height: '100%' }}>
      <nav style={{ display: 'flex', gap: 8, padding: '6px 10px', borderBottom: '1px solid var(--dsc-border, #7774)' }}>
        <button type="button" aria-pressed={tab === 'chat'} onClick={() => setTab('chat')}>Chat</button>
        <button type="button" aria-pressed={tab === 'workspace'} onClick={() => setTab('workspace')}>Workspace</button>
      </nav>
      {tab === 'chat' ? <>
        {__CHAT_MEMORY_ONLY__ ? <ExperienceNotice /> : null}
        {__CHAT_MEMORY_ONLY__ ? null : <GatewayControls />}
        <div style={{ position: 'relative', flex: '1 1 auto', minHeight: 0 }}><App /></div>
      </> : <div style={{ flex: '1 1 auto', minHeight: 0 }}><WorkspaceStudio /></div>}
    </div>
  )
}
const root = createRoot(document.getElementById('root') as HTMLElement)
root.render(<MobileShell />)
