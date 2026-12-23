/** Standalone full-page mobile entry for Capacitor WebView and ArkWeb. */
import { createRoot } from 'react-dom/client'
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

const root = createRoot(document.getElementById('root') as HTMLElement)
root.render(
  <div style={{ display: 'flex', flexDirection: 'column', height: '100%' }}>
    {__CHAT_MEMORY_ONLY__ ? <ExperienceNotice /> : null}
    {__CHAT_MEMORY_ONLY__ ? null : <GatewayControls />}
    <div style={{ position: 'relative', flex: '1 1 auto', minHeight: 0 }}>
      <App />
    </div>
  </div>
)
