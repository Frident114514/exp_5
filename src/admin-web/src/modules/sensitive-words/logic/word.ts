/*
行为：为词条保存提供与服务端一致的长度校验。
实现：去除首尾空白，用 Unicode 码点计数；重复词由后端规范化后判定。
*/
export function validateWord(input: string): string {
  const word = input.trim()
  if (!word || Array.from(word).length > 100) {
    throw new Error('敏感词须为 1 至 100 个字符')
  }
  return word
}
