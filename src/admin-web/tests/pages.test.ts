import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import type { Router } from 'vue-router'

import App from '../src/App.vue'
import type { AuthState } from '../src/modules/auth/logic/authState'

let appRouter: Router
let auth: AuthState
let wrapper: ReturnType<typeof mount> | undefined

/*
行为：在完整前端页面中登录演示管理员。
实现：填写表单并提交，等待真实前端认证与路由流程完成。
*/
async function loginAdmin(): Promise<void> {
  await wrapper!.find('input[name="account"]').setValue('demo_admin')
  await wrapper!.find('input[name="password"]').setValue('demo1234')
  await wrapper!.find('form').trigger('submit')
  await vi.waitFor(() => expect(appRouter.currentRoute.value.path).toBe('/overview'), {
    timeout: 2000,
  })
  await appRouter.push('/users')
  await vi.waitFor(() => expect(wrapper!.findAll('.el-table__body tbody tr')).toHaveLength(10), {
    timeout: 2000,
  })
}

/*
行为：只登录并停留在总览页。
实现：等待统计和敏感词数量返回，便于检查关键指标。
*/
async function loginToOverview(): Promise<void> {
  await openApp()
  await wrapper!.find('input[name="account"]').setValue('demo_admin')
  await wrapper!.find('input[name="password"]').setValue('demo1234')
  await wrapper!.find('form').trigger('submit')
  await vi.waitFor(() => expect(appRouter.currentRoute.value.path).toBe('/overview'), {
    timeout: 2000,
  })
  await vi.waitFor(() => expect(wrapper!.text()).toContain('参与新提交内容的检查'), {
    timeout: 2000,
  })
}

beforeAll(async () => {
  vi.stubEnv('DEV', true)
  vi.stubEnv('MODE', 'demo')
  sessionStorage.clear()
  appRouter = (await import('../src/app/router')).router
  auth = (await import('../src/app/services')).auth
})

afterEach(async () => {
  auth.clearSession()
  await appRouter.replace('/login')
  wrapper?.unmount()
  wrapper = undefined
  document.body.innerHTML = ''
})

afterAll(() => vi.unstubAllEnvs())

/*
行为：挂载使用实际路由和 Element Plus 的后台应用。
实现：先导航目标地址，再将根组件挂到测试 DOM，等待异步页面解析。
*/
async function openApp(path = '/login'): Promise<void> {
  await appRouter.push(path)
  wrapper = mount(App, {
    attachTo: document.body,
    global: { plugins: [[ElementPlus, { locale: zhCn }], appRouter] },
  })
  await flushPromises()
}

/*
行为：从当前渲染的用户表格读取指定账号行。
实现：查询可能重新挂载表格，每次从页面查找最新行。
*/
function findUserRow(account: string) {
  return wrapper!.findAll('.el-table__body tbody tr').find((row) => row.text().includes(account))!
}

describe('后台页面与路由集成', () => {
  it('登录后先进入总览，指标来自真实统计响应，并可切换趋势天数', async () => {
    await loginToOverview()
    const cards = wrapper!.findAll('.kpi-card')
    expect(cards).toHaveLength(4)
    expect(cards[0]!.text()).toContain('25')
    expect(cards[3]!.text()).toContain('1')
    expect(wrapper!.findAll('.quick-entry')).toHaveLength(6)
    expect(wrapper!.text()).toContain('本次登录后还没有管理操作')
    await wrapper!
      .findAll('.el-radio-button')
      .find((item) => item.text() === '近 30 天')!
      .trigger('click')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('最近 30 天'), { timeout: 2000 })
  })

  it('未登录直接输入管理 URL 时显示登录页', async () => {
    await openApp('/posts')
    expect(appRouter.currentRoute.value.path).toBe('/login')
    expect(wrapper!.text()).toContain('欢迎回来')
    expect(wrapper!.find('.admin-shell').exists()).toBe(false)
  })

  it('普通用户与错误密码均留在登录页', async () => {
    await openApp()
    await wrapper!.find('input[name="account"]').setValue('demo_user')
    await wrapper!.find('input[name="password"]').setValue('demo1234')
    await wrapper!.find('form').trigger('submit')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('当前账号无后台访问权限'), {
      timeout: 2000,
    })
    expect(auth.hasSession.value).toBe(false)
    await wrapper!.find('input[name="password"]').setValue('wrong-password')
    await wrapper!.find('form').trigger('submit')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('账号或密码错误'), { timeout: 2000 })
    expect(appRouter.currentRoute.value.path).toBe('/login')
  })

  it('管理员查询和分页可操作，空结果与失败显示不同反馈', async () => {
    await openApp()
    await loginAdmin()
    expect(wrapper!.text()).toContain('26 条记录')
    const next = wrapper!.find('button.btn-next')
    await next.trigger('click')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('第 2 页'), { timeout: 2000 })
    const search = wrapper!.find('input[placeholder="输入账号或昵称"]')
    await search.setValue('没有这个用户')
    await wrapper!.find('form').trigger('submit')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('没有找到符合条件的记录'), {
      timeout: 2000,
    })
    expect(wrapper!.text()).toContain('第 1 页')
    await search.setValue('请求失败')
    await wrapper!.find('form').trigger('submit')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('演示请求失败'), { timeout: 2000 })
    expect(wrapper!.text()).toContain('刷新失败，当前为上次查询结果')
  })

  it('动态组合筛选与退出流程可操作', async () => {
    await openApp()
    await loginAdmin()
    await appRouter.push('/posts')
    await flushPromises()
    await vi.waitFor(() => expect(wrapper!.text()).toContain('24 条记录'), { timeout: 2000 })
    await wrapper!.find('input[placeholder="搜索动态正文"]').setValue('校园')
    await wrapper!.find('input[placeholder="例如 2"]').setValue('2')
    await wrapper!.find('input[placeholder="输入一个标签"]').setValue('校园')
    await wrapper!.find('form').trigger('submit')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('2 条记录'), { timeout: 2000 })
    expect(wrapper!.findAll('.el-table__body tbody tr')).toHaveLength(2)
    await wrapper!.find('button[aria-label="退出登录"]').trigger('click')
    await vi.waitFor(() => expect(appRouter.currentRoute.value.path).toBe('/login'))
    expect(wrapper!.find('.management-table').exists()).toBe(false)
    expect(auth.hasSession.value).toBe(false)
  })

  it('演示模式可以禁用虚构用户并重新读取该状态', async () => {
    await openApp()
    await loginAdmin()
    const account = 'student_005'
    const row = findUserRow(account)
    await row
      .findAll('button')
      .find((button) => button.text() === '禁用')!
      .trigger('click')
    const confirmDialog = () =>
      wrapper!
        .findAll('[role="dialog"]')
        .find((candidate) => candidate.text().includes('禁用后该用户无法登录'))
    await vi.waitFor(() => expect(confirmDialog()?.text()).toContain('student_005'), {
      timeout: 1000,
    })
    await confirmDialog()!
      .findAll('button')
      .find((button) => button.text() === '确认禁用')!
      .trigger('click')
    await vi.waitFor(
      () => {
        expect(wrapper!.text()).toContain('用户已禁用')
        expect(findUserRow(account).text()).toContain('已禁用')
        expect(
          findUserRow(account)
            .findAll('button')
            .map((button) => button.text()),
        ).toEqual(['查看'])
      },
      { timeout: 2500 },
    )
    await findUserRow(account)
      .findAll('button')
      .find((button) => button.text() === '查看')!
      .trigger('click')
    const detail = () =>
      wrapper!.findAll('[role="dialog"]').find((candidate) => candidate.text().includes('用户详情'))
    await vi.waitFor(() => expect(detail()?.text()).toContain('student_005'), {
      timeout: 1000,
    })
    await appRouter.push('/overview')
    await flushPromises()
    const operations = wrapper!.find('.operation-list')
    expect(operations.text()).toContain('禁用用户')
    expect(operations.text()).toContain('student_005')
  })

  it('状态页签只在当前页内筛选用户', async () => {
    await openApp()
    await loginAdmin()
    const tabCount = (name: string) =>
      Number(
        wrapper!
          .findAll('.el-radio-button')
          .find((item) => item.text().startsWith(name))!
          .text()
          .replace(/\D/g, ''),
      )
    const disabledCount = tabCount('已禁用')
    const activeCount = tabCount('正常')
    await wrapper!
      .findAll('.el-radio-button')
      .find((item) => item.text().startsWith('已禁用'))!
      .trigger('click')
    await flushPromises()
    const rows = wrapper!.findAll('.el-table__body tbody tr')
    expect(rows).toHaveLength(disabledCount)
    expect(disabledCount).toBeGreaterThan(0)
    for (const row of rows) expect(row.text()).toContain('已禁用')
    await wrapper!
      .findAll('.el-radio-button')
      .find((item) => item.text().startsWith('正常'))!
      .trigger('click')
    await flushPromises()
    expect(wrapper!.findAll('.el-table__body tbody tr')).toHaveLength(activeCount)
    expect(activeCount + disabledCount).toBe(10)
  })

  it('演示模式可预览样例正文，改密入口提示使用真实后台', async () => {
    await openApp()
    await loginAdmin()
    await appRouter.push('/posts')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('24 条记录'), { timeout: 2000 })
    const row = wrapper!
      .findAll('.el-table__body tbody tr')
      .find((item) => item.text().includes('1 个媒体'))!
    expect(row.find('.post-thumb.type-image').exists()).toBe(true)
    expect(row.find('img').exists()).toBe(false)
    const excerpt = row.find('.post-excerpt').text()
    await row
      .findAll('button')
      .find((button) => button.text() === '查看')!
      .trigger('click')
    await vi.waitFor(() => expect(wrapper!.find('.post-preview .preview-text').exists()).toBe(true))
    const dialog = wrapper!
      .findAll('[role="dialog"]')
      .find((candidate) => candidate.find('.post-preview').exists())!
    expect(dialog.find('.preview-text').text()).toBe(excerpt)
    expect(dialog.find('img, video').exists()).toBe(false)
    await dialog
      .findAll('button')
      .find((button) => button.text() === '关闭预览')!
      .trigger('click')
    await wrapper!
      .findAll('button')
      .find((button) => button.text() === '修改密码')!
      .trigger('click')
    expect(wrapper!.text()).toContain('样例账号使用固定密码')
    expect(wrapper!.find('input[name="oldPassword"]').exists()).toBe(false)
  })

  it('敏感词在侧边表单新增和编辑，批量停用逐条提交', async () => {
    await openApp()
    await loginAdmin()
    await appRouter.push('/sensitive-words')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('2 条记录'), { timeout: 2000 })
    const form = wrapper!.find('.word-form form')
    await form.find('input').setValue('联调测试词')
    await form.trigger('submit')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('敏感词已新增'), {
      timeout: 2000,
    })
    expect(wrapper!.findAll('.el-table__body tbody tr')).toHaveLength(3)
    expect(form.find('input').element.value).toBe('')

    const created = wrapper!
      .findAll('.el-table__body tbody tr')
      .find((item) => item.text().includes('联调测试词'))!
    await created
      .findAll('button')
      .find((button) => button.text() === '编辑')!
      .trigger('click')
    expect(wrapper!.find('.word-form').text()).toContain('编辑敏感词')
    await form.find('input').setValue('联调修改词')
    await form.trigger('submit')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('敏感词已更新'), {
      timeout: 2000,
    })
    expect(wrapper!.text()).toContain('联调修改词')

    const boxes = wrapper!.findAll('.el-table__body .el-checkbox__original')
    await boxes[0]!.setValue(true)
    await boxes[1]!.setValue(true)
    await flushPromises()
    const batchButton = wrapper!.findAll('button').find((button) => button.text() === '批量停用')!
    expect(batchButton.attributes('disabled')).toBeUndefined()
    await batchButton.trigger('click')
    const dialog = wrapper!.find('[role="dialog"]')
    expect(dialog.text()).toContain('已勾选 2 个词条')
    await dialog
      .findAll('button')
      .find((button) => button.text() === '确认停用')!
      .trigger('click')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('已停用 1 个词条'), {
      timeout: 2500,
    })
    expect(wrapper!.text()).toContain('1 个已是停用状态')
  })

  it('校园榜单切换条目类型和榜色，月榜空结果时仍显示周榜', async () => {
    await openApp('/rankings')
    expect(appRouter.currentRoute.value.path).toBe('/login')
    expect(appRouter.currentRoute.value.query.returnTo).toBe('/rankings')
    await wrapper!.find('input[name="account"]').setValue('demo_admin')
    await wrapper!.find('input[name="password"]').setValue('demo1234')
    await wrapper!.find('form').trigger('submit')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('麻辣香锅'), { timeout: 2500 })
    await wrapper!
      .findAll('.el-radio-button')
      .find((button) => button.text() === '黑榜')!
      .trigger('click')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('麻辣香锅'), { timeout: 2000 })
    await wrapper!
      .findAll('.el-radio-button')
      .find((button) => button.text() === '老师')!
      .trigger('click')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('本月暂无符合条件的条目'), {
      timeout: 2000,
    })
    expect(wrapper!.findAll('.weekly-board .el-table__body tbody tr')).toHaveLength(3)
  })

  it('动态列表可按业务类型筛选，并显示预约时间、名额和剩余库存', async () => {
    await openApp()
    await loginAdmin()
    await appRouter.push('/posts')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('24 条记录'), { timeout: 2000 })
    expect(wrapper!.findAll('.appointment-line').length).toBeGreaterThan(0)
    wrapper!
      .findAllComponents({ name: 'ElSelect' })[0]!
      .vm.$emit('update:modelValue', 'HELP_WANTED')
    await wrapper!.find('form').trigger('submit')
    await vi.waitFor(() => expect(wrapper!.findAll('.appointment-line')).toHaveLength(4), {
      timeout: 2000,
    })
    expect(wrapper!.text()).toContain('4 条记录')
    const rows = wrapper!.findAll('.el-table__body tbody tr')
    for (const row of rows) {
      expect(row.text()).toContain('缺人')
      expect(row.text()).toMatch(/名额 4 · 剩余 \d/)
    }
    expect(rows.filter((row) => row.text().includes('已满'))).toHaveLength(2)
  })

  it('批量审核按范围预览、可取消，确认全部后刷新并汇总', async () => {
    await openApp()
    await loginAdmin()
    await appRouter.push('/campus-entities')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('2 条记录'), { timeout: 2000 })
    const { api } = await import('../src/app/services')
    const review = vi.spyOn(api, 'reviewCampusEntity').mockResolvedValue(undefined)
    try {
      const click = async (label: string) =>
        wrapper!
          .findAll('button')
          .find((button) => button.text() === label)!
          .trigger('click')
      for (const [label, count] of [
        ['一键通过菜品', '菜品 1 条，老师 0 条'],
        ['一键通过老师', '菜品 0 条，老师 1 条'],
        ['全部通过', '菜品 1 条，老师 1 条'],
      ] as const) {
        await click(label)
        await vi.waitFor(() => expect(wrapper!.text()).toContain(count), { timeout: 2000 })
        if (label !== '全部通过') await click('取消')
      }
      await click('确认通过 2 条')
      await vi.waitFor(
        () => {
          expect(wrapper!.text()).toContain('成功 2 条，失败 0 条')
          expect(review).toHaveBeenCalledTimes(2)
        },
        { timeout: 3000 },
      )
    } finally {
      review.mockRestore()
    }
  })

  it('条目默认显示待审核，通过和拒绝后进入对应状态，拒绝必须填写理由', async () => {
    await openApp()
    await loginAdmin()
    await appRouter.push('/campus-entities')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('2 条记录'), { timeout: 2000 })
    const rows = () => wrapper!.findAll('.el-table__body tbody tr')
    const dialog = (title: string) =>
      wrapper!.findAll('[role="dialog"]').find((candidate) => candidate.text().includes(title))!
    const selectStatus = async (value: string) => {
      wrapper!.findAllComponents({ name: 'ElSelect' })[1]!.vm.$emit('update:modelValue', value)
      await wrapper!.find('form').trigger('submit')
    }

    await rows()
      .find((row) => row.text().includes('黄焖鸡米饭'))!
      .findAll('button')
      .find((button) => button.text() === '通过')!
      .trigger('click')
    await dialog('通过条目')
      .findAll('button')
      .find((button) => button.text() === '确认通过')!
      .trigger('click')
    await vi.waitFor(
      () => {
        expect(wrapper!.text()).toContain('条目已通过')
        expect(wrapper!.text()).toContain('1 条记录')
      },
      { timeout: 2500 },
    )

    await rows()
      .find((row) => row.text().includes('陈明'))!
      .findAll('button')
      .find((button) => button.text() === '拒绝')!
      .trigger('click')
    await dialog('拒绝条目')
      .findAll('button')
      .find((button) => button.text() === '确认拒绝')!
      .trigger('click')
    await vi.waitFor(() => expect(dialog('拒绝条目').text()).toContain('拒绝理由须为'), {
      timeout: 1000,
    })
    await dialog('拒绝条目').find('textarea').setValue('院系信息无法核实')
    await dialog('拒绝条目')
      .findAll('button')
      .find((button) => button.text() === '确认拒绝')!
      .trigger('click')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('条目已拒绝'), { timeout: 2500 })
    await vi.waitFor(() => expect(wrapper!.text()).toContain('没有符合条件的条目'), {
      timeout: 2500,
    })

    await selectStatus('APPROVED')
    await vi.waitFor(
      () => {
        expect(wrapper!.text()).toContain('麻辣香锅')
        expect(wrapper!.text()).toContain('黄焖鸡米饭')
      },
      { timeout: 2000 },
    )
    await selectStatus('REJECTED')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('同名教师'), { timeout: 2000 })
    expect(wrapper!.text()).toContain('理由：院系信息无法核实')

    await appRouter.push('/overview')
    await flushPromises()
    const operations = wrapper!.find('.operation-list').text()
    expect(operations).toContain('通过条目')
    expect(operations).toContain('拒绝条目')
  })

  it('热搜词必须填写原因才能屏蔽，屏蔽后从榜单移到已屏蔽列表，恢复后回到榜单', async () => {
    await openApp()
    await loginAdmin()
    await appRouter.push('/hot-searches')
    await vi.waitFor(() => expect(wrapper!.text()).toContain('晚霞'), { timeout: 2000 })
    const hotList = () => wrapper!.find('.hot-list')
    const blockedList = () => wrapper!.find('.blocked-list')
    expect(hotList().text()).toContain('食堂')
    expect(blockedList().text()).toContain('广告引流')

    await hotList()
      .findAll('li')
      .find((item) => item.text().includes('食堂'))!
      .findAll('button')
      .find((button) => button.text() === '屏蔽')!
      .trigger('click')
    const dialog = () =>
      wrapper!
        .findAll('[role="dialog"]')
        .find((candidate) => candidate.text().includes('屏蔽热搜词'))
    await dialog()!
      .findAll('button')
      .find((button) => button.text() === '确认屏蔽')!
      .trigger('click')
    await vi.waitFor(() => expect(dialog()!.text()).toContain('屏蔽原因须为'), {
      timeout: 1000,
    })
    expect(hotList().text()).toContain('食堂')

    await dialog()!.find('input').setValue('广告')
    await dialog()!
      .findAll('button')
      .find((button) => button.text() === '确认屏蔽')!
      .trigger('click')
    await vi.waitFor(
      () => {
        expect(wrapper!.text()).toContain('热搜词已屏蔽')
        expect(hotList().text()).not.toContain('食堂')
        expect(blockedList().text()).toContain('食堂')
        expect(blockedList().text()).toContain('原因：广告')
      },
      { timeout: 2500 },
    )

    await blockedList()
      .findAll('li')
      .find((item) => item.text().includes('食堂'))!
      .findAll('button')
      .find((button) => button.text() === '恢复')!
      .trigger('click')
    await wrapper!
      .findAll('[role="dialog"]')
      .find((candidate) => candidate.text().includes('恢复热搜词'))!
      .findAll('button')
      .find((button) => button.text() === '确认恢复')!
      .trigger('click')
    await vi.waitFor(
      () => {
        expect(wrapper!.text()).toContain('热搜词已恢复')
        expect(hotList().text()).toContain('食堂')
        expect(blockedList().text()).not.toContain('食堂')
      },
      { timeout: 2500 },
    )

    await appRouter.push('/overview')
    await flushPromises()
    const operations = wrapper!.find('.operation-list').text()
    expect(operations).toContain('屏蔽热搜词')
    expect(operations).toContain('恢复热搜词')
  })
})
