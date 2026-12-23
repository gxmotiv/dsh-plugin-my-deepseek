from pathlib import Path
import base64, json
def write_b64(path, content):
    Path(path).write_bytes(base64.b64decode(base64.b64encode(content.encode('utf-8'))))
def replace(path,old,new):
    p=Path(path); s=p.read_text()
    if old not in s: raise SystemExit('Patch anchor missing in '+path+': '+old[:70])
    write_b64(path,s.replace(old,new,1))
sd='vendor/chat-demo-src/components/settings/SettingsDialog.tsx'
replace(sd,"import { AccountField } from '../../../../web/src/components/AccountField.js'\n","import { AccountField } from '../../../../web/src/components/AccountField.js'\nimport { ProviderSettings } from '../../../../web/src/components/ProviderSettings.js'\n")
replace(sd,"const sections: { value: SettingsSection; label: TranslationKey; icon: ReactNode }[] = [","const sections: { value: SettingsSection; label: TranslationKey | 'Models'; icon: ReactNode }[] = [")
replace(sd,"  { value: 'data', label: 'settingDialogAsideDataOptionLabel', icon: <IconDataOutline16 /> },\n]","  { value: 'data', label: 'settingDialogAsideDataOptionLabel', icon: <IconDataOutline16 /> },\n  { value: 'models', label: 'Models', icon: <IconSettingsOutline16 /> },\n]")
replace(sd,'{t(item.label)}',"{item.label === 'Models' ? 'Models' : t(item.label)}")
replace(sd,"{section === 'general' ? (","{section === 'models' ? <ProviderSettings /> : section === 'general' ? (")
st='vendor/chat-demo-src/components/settings/settingsDialogState.ts'
replace(st,"export type SettingsSection = 'general' | 'data'","export type SettingsSection = 'general' | 'data' | 'models'")
mobile=Path('web/src/entries/mobile.tsx').read_text()
if "import { GatewayControls } from '../components/GatewayControls.js'" not in mobile or '<GatewayControls />' not in mobile: raise SystemExit('GatewayControls is not wired into the mobile entry')
account=Path('web/src/components/AccountField.tsx'); s=account.read_text()
s=s.replace("import { ProviderSettings } from './ProviderSettings.js'\n",'').replace("import { isLocalGatewayMode } from '../shared/local-gateway.js'\n",'')
s=s.replace("return <>{accountRow}<HybridTokenSettings />{isLocalGatewayMode() ? <ProviderSettings /> : null}</>","return <>{accountRow}<HybridTokenSettings /></>"); write_b64(account,s)
plugin=Path('android/android/app/src/main/java/com/wskbuild/mydeepseek/LocalGatewayPlugin.java'); s=plugin.read_text()
s=s.replace('import com.wskbuild.mydeepseek.gateway.LocalGatewayService;\n','import com.wskbuild.mydeepseek.gateway.LocalGatewayService;\nimport com.wskbuild.mydeepseek.gateway.GatewayStore;\n').replace('new LocalGatewayService.GatewayStore(getContext())','new GatewayStore(getContext())'); write_b64(plugin,s)
service=Path('android/android/app/src/main/java/com/wskbuild/mydeepseek/gateway/LocalGatewayService.java'); s=service.read_text()
marker='    /** Encrypted provider credentials and non-secret provider configuration. */'
if marker not in s: raise SystemExit('Nested GatewayStore block not found in LocalGatewayService.java')
write_b64(service,s[:s.index(marker)]+'}\n')
controls=Path('web/src/components/GatewayControls.tsx'); s=controls.read_text()
s=s.replace("<div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 8,", "<div data-testid=\"GatewayControls\" style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 8,"); write_b64(controls,s)
for name in ['vendor/chat-demo-src/i18n/en.ts','vendor/chat-demo-src/i18n/zh.ts']:
    p=Path(name); s=p.read_text().replace('settingsCompactionHarness','settingsCompactionDeepSeek').replace('DeepSeek Harness (default)','DeepSeek (default)').replace('DeepSeek Harness（默认）','DeepSeek（默认）'); write_b64(name,s)
p=Path(sd); write_b64(sd,p.read_text().replace('settingsCompactionHarness','settingsCompactionDeepSeek'))
p=Path('locale/en.json'); d=json.loads(p.read_text()); d['meta']['description']='A native DeepSeek chat app with local conversations, account sign-in, provider routing, and local encrypted credentials.'; write_b64(p,json.dumps(d,ensure_ascii=False,indent=2)+'\n')
p=Path('locale/zh.json'); d=json.loads(p.read_text()); d['meta']['description']='DeepSeek 原生聊天应用，支持本地会话、账号登录、模型供应商路由和本地加密凭据。'; write_b64(p,json.dumps(d,ensure_ascii=False,indent=2)+'\n')
p=Path('package.json'); d=json.loads(p.read_text()); d['description']='Unofficial DeepSeek chat app with local conversation storage and an optional local multi-provider gateway.'; d['keywords']=[x for x in d.get('keywords',[]) if 'harness' not in x.lower() and x.lower()!='dsh']; write_b64(p,json.dumps(d,ensure_ascii=False,indent=2)+'\n')
