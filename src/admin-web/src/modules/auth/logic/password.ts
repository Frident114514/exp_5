// Java String.isBlank() 不包含不换行空格，但包含 U+001C 到 U+001F。
const blankPassword = /^(?:(?![\u00a0\u2007\u202f])\p{Z})$/u

/*
行为：判断单个字符是否属于 Java String.isBlank 的空白字符。
实现：按 ASCII 控制字符区间和 Unicode 分隔符判断，保留不换行空格。
*/
function isBlankCharacter(character: string): boolean {
  const code = character.charCodeAt(0)
  return (code >= 9 && code <= 13) || (code >= 28 && code <= 31) || blankPassword.test(character)
}

/*
行为：检查密码表单并返回首个需要修正的字段。
实现：按 Unicode 码点和 UTF-8 字节校验，不修改用户输入。
*/
export function validatePasswordChange(
  oldPassword: string,
  newPassword: string,
  confirmation: string,
) {
  const encoder = new TextEncoder()
  for (const [field, value, label] of [
    ['oldPassword', oldPassword, '原密码'],
    ['newPassword', newPassword, '新密码'],
  ] as const) {
    const characters = Array.from(value)
    if (
      characters.length < 8 ||
      encoder.encode(value).length > 72 ||
      characters.every(isBlankCharacter)
    ) {
      return { field, message: `${label}须至少 8 个字符、最多 72 字节，且不能全为空白。` }
    }
  }
  if (oldPassword === newPassword) {
    return { field: 'newPassword', message: '新密码不能与原密码相同。' } as const
  }
  if (confirmation !== newPassword) {
    return { field: 'confirmation', message: '两次输入的新密码不一致。' } as const
  }
  return null
}
