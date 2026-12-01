// 前端 UI 端到端验证：用 Playwright 驱动本机 Edge，真实点击登录并逐页检查渲染。
// 跑法：先起前端，再 node tests/ui_check.mjs
//   - 本地开发：前端 5173（Vite），默认值
//   - 容器部署：UI_BASE=http://127.0.0.1 node tests/ui_check.mjs
import { chromium } from '../frontend/node_modules/playwright-core/index.mjs'

const EDGE = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe'
const BASE = process.env.UI_BASE || 'http://127.0.0.1:5173'
const SHOT_DIR = 'D:\\deepseek\\观澜\\项目\\tests\\'

let passed = 0
const check = (name, ok, detail = '') => {
  console.log((ok ? 'PASS ' : 'FAIL ') + name + (detail ? '  ' + detail : ''))
  if (!ok) throw new Error(name)
  passed++
}

const browser = await chromium.launch({ executablePath: EDGE, headless: true })
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
const errors = []
page.on('pageerror', e => errors.push(e.message))

try {
  // 1. 登录页
  await page.goto(BASE + '/login', { waitUntil: 'networkidle' })
  check('登录页标题渲染', await page.locator('h1').innerText() === '智能排课系统')
  await page.getByRole('button', { name: '登录' }).click()
  await page.waitForURL('**/schedule', { timeout: 10000 })
  check('登录成功跳转到课表页', page.url().includes('/schedule'))

  // 2. 课表页：菜单、网格、生成按钮
  check('左侧菜单渲染', await page.getByText('课表管理', { exact: true }).count() >= 1)
  check('课表网格表头渲染', await page.getByText('周一', { exact: true }).count() >= 1)
  check('生成课表按钮存在', await page.getByRole('button', { name: '生成课表' }).count() === 1)

  // 课表数据一致性：只断言表头不够——网格渲染逻辑坏了也照样"通过"。
  // 这里等明细区出现后，用「标题里的条数」和「表格实际行数」互相校验，
  // 再要求"有数据时网格里必须出现课程块"，这样才真正覆盖渲染链路。
  // 不写死条数：干净库可能是 0 条，本地库可能是 4 条，两种都要能通过。
  await page.locator('h3', { hasText: '排课明细' }).first().waitFor({ timeout: 15000 })
  // 标题一出现就要立刻读会读到「0 条」——那时接口还没回来。
  // 先给一轮渲染时间，再同时读标题和行数，保证两者取的是同一时刻的状态。
  await page.waitForTimeout(1500)
  const headingText = await page.locator('h3', { hasText: '排课明细' }).first().innerText()
  const expectRows = Number((headingText.match(/(\d+)/) || [0, 0])[1])
  const renderedRows = await page.locator('.el-table__row').count()
  const chips = await page.locator('.course-chip').count()
  check('课表明细行数与标题条数一致', renderedRows === expectRows,
        `标题=${expectRows} 实际行=${renderedRows}`)
  check('有排课时网格渲染出课程块', expectRows === 0 || chips > 0,
        `条数=${expectRows} 课程块=${chips}`)
  await page.screenshot({ path: SHOT_DIR + 'ui-schedule.png', fullPage: true })

  // 3. 逐页验证 CRUD 页面能加载且表格有数据
  const pages = [
    ['/teacher', '教师管理', 'T1 高数教师'],
    ['/classroom', '教室管理', 'R101'],
    ['/course', '课程管理', '高等数学'],
    ['/term', '学期管理', '2026-2027学年第一学期'],
    ['/constraint', '约束规则', 'TEACHER_ONLY_AVAILABLE'],
    ['/user', '用户管理', 'admin'],
    ['/role', '角色管理', '管理员'],
    ['/audit', '审计日志', 'CONFIRM']
  ]
  for (const [path, title, expectText] of pages) {
    await page.goto(BASE + path, { waitUntil: 'networkidle' })
    await page.waitForTimeout(500)
    check(`${title} 页面标题`, await page.getByRole('heading', { name: title }).count() >= 1)
    check(`${title} 表格有数据`, (await page.locator('.el-table__row').count()) > 0, expectText)
  }

  // 4. AI 问答页：提问并拿到答案
  await page.goto(BASE + '/ai', { waitUntil: 'networkidle' })
  check('AI 页面标题', await page.getByRole('heading', { name: 'AI 排课规则问答' }).count() >= 1)
  await page.locator('input[placeholder*="输入排课规则问题"]').fill('每节课多长时间？')
  await page.getByRole('button', { name: '提问' }).click()
  // 等 skeleton 消失（回答渲染完成），最多 30 秒
  await page.locator('.qa-item .a .el-skeleton').first().waitFor({ state: 'detached', timeout: 30000 })
  const answerText = await page.locator('.qa-item .a').first().innerText()
  check('AI 回答渲染', answerText.length > 10, answerText.slice(0, 100))
  await page.screenshot({ path: SHOT_DIR + 'ui-ai.png', fullPage: true })

  // 5. 无 JS 运行时错误
  check('无前端 JS 运行时错误', errors.length === 0, errors.join(' | '))

  await browser.close()
  console.log(`\n全部 ${passed} 项 UI 检查通过`)
} catch (e) {
  await browser.close()
  console.error('\nUI 检查失败：', e.message)
  if (errors.length) console.error('页面错误：', errors.join(' | '))
  process.exit(1)
}
