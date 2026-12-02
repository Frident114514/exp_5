import { describe, expect, it } from 'vitest'

import { validatePasswordChange } from '../src/modules/auth/logic/password'

const oldPassword = ' test-old '

describe('改密输入校验', () => {
  it('码点与字节分别校验，首尾空白也参与比较', () => {
    const maxSize = '😀'.repeat(18)
    expect(validatePasswordChange(oldPassword, maxSize, maxSize)).toBeNull()
    expect(validatePasswordChange(oldPassword, maxSize + ' ', maxSize + ' ')).toMatchObject({
      field: 'newPassword',
    })
    expect(validatePasswordChange(oldPassword, '😀'.repeat(7), '😀'.repeat(7))).toMatchObject({
      field: 'newPassword',
    })
    expect(validatePasswordChange(oldPassword, ' test-new ', 'test-new')).toMatchObject({
      field: 'confirmation',
    })
    expect(validatePasswordChange(oldPassword, ' test-new ', ' test-new ')).toBeNull()
  })

  it('拒绝全空白、与原密码相同或无效的原密码', () => {
    expect(validatePasswordChange(oldPassword, '　'.repeat(8), '　'.repeat(8))).toMatchObject({
      field: 'newPassword',
    })
    expect(validatePasswordChange(oldPassword, oldPassword, oldPassword)).toMatchObject({
      field: 'newPassword',
    })
    expect(validatePasswordChange('short', 'test-new', 'test-new')).toMatchObject({
      field: 'oldPassword',
    })
  })
})
