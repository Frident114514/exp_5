import { describe, expect, it } from 'vitest'

/*
行为：读取入口和全部 Vue 单文件组件的源码。
实现：由 Vite 在测试中加载真实文件，不依赖模拟的组件注册表。
*/
const entry = import.meta.glob('../src/main.ts', {
  eager: true,
  query: '?raw',
  import: 'default',
})['../src/main.ts'] as string
const components = import.meta.glob('../src/**/*.vue', {
  eager: true,
  query: '?raw',
  import: 'default',
}) as Record<string, string>

/*
行为：把 Element Plus 的组件导出名转换为模板标签。
实现：在连续大写字母前插入连字符并转为小写，例如 ElRadioButton 对应 el-radio-button。
*/
function tagName(component: string): string {
  return component.replace(/([a-z0-9])([A-Z])/g, '$1-$2').toLowerCase()
}

describe('Element Plus 按需注册', () => {
  it('模板中使用的每个 Element Plus 组件都已全局注册或在页面内导入', () => {
    const registered = new Set(
      [...entry.matchAll(/\b(El[A-Z]\w*)\b/g)].map((match) => tagName(match[1]!)),
    )
    const missing: string[] = []
    for (const [file, source] of Object.entries(components)) {
      const script = source.match(/<script[^>]*>([\s\S]*?)<\/script>/)?.[1] ?? ''
      const imported = new Set(
        [...script.matchAll(/\b(El[A-Z]\w*)\b/g)].map((match) => tagName(match[1]!)),
      )
      const used = new Set([
        ...[...source.matchAll(/<(el-[a-z-]+)/g)].map((match) => match[1]!),
        ...[...source.matchAll(/<(El[A-Z]\w*)/g)].map((match) => tagName(match[1]!)),
      ])
      for (const tag of used) {
        if (!registered.has(tag) && !imported.has(tag)) missing.push(`${file}: <${tag}>`)
      }
    }
    expect(missing).toEqual([])
  })
})
