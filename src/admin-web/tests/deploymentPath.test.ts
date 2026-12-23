import { afterEach, expect, it, vi } from 'vitest'

afterEach(() => {
  vi.unstubAllEnvs()
  window.history.replaceState(null, '', '/')
})

it('从 /admin/posts 深链接打开管理端时，登录跳转及返回链接都保留部署路径', async () => {
  vi.stubEnv('BASE_URL', '/admin/')
  window.history.replaceState(null, '', '/admin/posts')
  const { router } = await import('../src/app/router')
  try {
    await router.push(router.options.history.location)
    const login = router.currentRoute.value
    expect(login.name).toBe('login')
    expect(login.query.returnTo).toBe('/posts')
    expect(window.location.pathname).toBe('/admin/login')
    expect(router.resolve(String(login.query.returnTo)).href).toBe('/admin/posts')
  } finally {
    router.options.history.destroy()
  }
})
