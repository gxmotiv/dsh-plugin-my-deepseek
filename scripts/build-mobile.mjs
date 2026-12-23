/**
 * Build a self-contained page for Capacitor and ArkWeb.
 *
 * Args:
 *   --out <dir>       output directory, default build/mobile/www
 *   --memory-only     keep session state and credentials in memory only
 */
import { readFileSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { rspack } from '@rspack/core'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const packageVersion = JSON.parse(readFileSync(path.join(root, 'package.json'), 'utf8')).version
const targets = ['chrome >= 110', 'edge >= 110', 'safari >= 16', 'firefox >= 110']
const args = process.argv.slice(2)
const outIndex = args.indexOf('--out')
const outDir = outIndex >= 0 ? path.resolve(root, args[outIndex + 1]) : path.join(root, 'build', 'mobile', 'www')
const memoryOnly = args.includes('--memory-only')
const appTarget = memoryOnly ? 'web' : 'native'

/** @type {import('@rspack/core').Configuration} */
const config = {
  mode: 'production',
  target: 'web',
  devtool: false,
  entry: path.join(root, 'web', 'src', 'entries', 'mobile.tsx'),
  output: { path: outDir, filename: 'app.js', cssFilename: 'app.css', publicPath: './', clean: true },
  resolve: { extensions: ['.tsx', '.ts', '.js'], extensionAlias: { '.js': ['.ts', '.tsx', '.js'] } },
  module: {
    parser: { 'css/module': { namedExports: false } },
    generator: { 'css/module': { localIdentName: '[local]-[hash:6]' } },
    rules: [
      { test: /\.module\.css$/, type: 'css/module', use: [{ loader: 'builtin:lightningcss-loader', options: { targets } }] },
      { test: /\.css$/, exclude: /\.module\.css$/, type: 'css', use: [{ loader: 'builtin:lightningcss-loader', options: { targets } }] },
      {
        test: /\.(j|t)sx?$/,
        exclude: /[\\/]node_modules[\\/]/,
        loader: 'builtin:swc-loader',
        options: { jsc: { parser: { syntax: 'typescript', tsx: true }, transform: { react: { runtime: 'automatic' } } }, env: { targets } },
        type: 'javascript/auto',
      },
      { test: /\.(woff2?|ttf|otf|eot)$/, type: 'asset/inline' },
    ],
  },
  optimization: { minimize: true, splitChunks: false },
  plugins: [
    new rspack.DefinePlugin({
      __API_ORIGIN__: JSON.stringify(process.env.DSH_CHAT_API_ORIGIN ?? (memoryOnly ? 'https://api.deepseek.com' : 'http://127.0.0.1:8787')),
      __CHAT_MEMORY_ONLY__: JSON.stringify(memoryOnly),
      __APP_VERSION__: JSON.stringify(packageVersion),
      __APP_TARGET__: JSON.stringify(appTarget),
    }),
    new rspack.optimize.LimitChunkCountPlugin({ maxChunks: 1 }),
    new rspack.HtmlRspackPlugin({ template: path.join(root, 'web', 'src', 'entries', 'mobile.html'), filename: 'index.html', inject: true, scriptLoading: 'defer' }),
  ],
  performance: { hints: false },
  stats: 'errors-warnings',
}

rspack(config, (error, stats) => {
  if (error) { console.error(error); process.exitCode = 1; return }
  const info = stats?.toJson({ all: false, errors: true, warnings: true })
  for (const warning of info?.warnings ?? []) console.warn(warning.message ?? warning)
  const errors = info?.errors ?? []
  for (const failure of errors) console.error(failure.message ?? failure)
  if (errors.length > 0 || stats?.hasErrors()) { process.exitCode = 1; return }
  const KiB = (file) => `${(readFileSync(path.join(outDir, file)).length / 1024).toFixed(0)} KiB`
  console.log(`built ${path.relative(root, outDir)} (index.html ${KiB('index.html')}, app.js ${KiB('app.js')}, app.css ${KiB('app.css')})`)
})
