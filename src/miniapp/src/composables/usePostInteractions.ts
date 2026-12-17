/**
 * 列表卡片互动（点赞 / 评论 / 评分）· 维护人：M05
 *
 * 广场与作者主页共用：
 *   - 点赞在当前卡片直接切换，成功后更新数量和状态；同一帖子等待期间不重复提交；
 *   - 评论与评分由页面上的 PostActionSheet 承担，本组合式函数只管理弹层状态与结果回写；
 *   - 未登录统一走 requireLogin()，登录后回到当前页面。
 */
import { ref } from 'vue'
import type { Comment, PostRatingResult, PostSummary } from '@/api/types.ts'
import { likePost, unlikePost } from '@/api/campus.ts'
import { describeError } from '@/api/errors.ts'
import { openRoute, requireLogin } from '@/utils/navigate.ts'
import { toastError } from '@/utils/feedback.ts'

export function usePostInteractions(findPost: (id: number) => PostSummary | undefined) {
  const sheetVisible = ref(false)
  const sheetMode = ref<'comment' | 'rating'>('comment')
  const sheetPostId = ref(0)
  const sheetRating = ref<number | null>(null)
  const likingIds = ref<number[]>([])

  async function onLike(post: PostSummary): Promise<void> {
    if (!requireLogin()) return
    if (likingIds.value.includes(post.id)) return
    likingIds.value = [...likingIds.value, post.id]
    const wasLiked = !!post.liked
    try {
      const result = wasLiked ? await unlikePost(post.id) : await likePost(post.id)
      const current = findPost(post.id)
      if (current) {
        current.liked = result.active
        if (result.active !== wasLiked) {
          current.likeCount = Math.max(0, (current.likeCount ?? 0) + (result.active ? 1 : -1))
        }
      }
    } catch (error) {
      toastError(describeError(error))
    } finally {
      likingIds.value = likingIds.value.filter((id) => id !== post.id)
    }
  }

  function openComment(post: PostSummary): void {
    if (!requireLogin()) return
    sheetPostId.value = post.id
    sheetRating.value = post.myRating ?? null
    sheetMode.value = 'comment'
    sheetVisible.value = true
  }

  function openRate(post: PostSummary): void {
    if (!requireLogin()) return
    sheetPostId.value = post.id
    sheetRating.value = post.myRating ?? null
    sheetMode.value = 'rating'
    sheetVisible.value = true
  }

  function onCommentCreated(_comment: Comment): void {
    const current = findPost(sheetPostId.value)
    if (current) current.commentCount = (current.commentCount ?? 0) + 1
  }

  function onRatingUpdated(result: PostRatingResult): void {
    const current = findPost(sheetPostId.value)
    if (current) {
      current.rating = result.rating
      current.myRating = result.score
    }
  }

  function openAuthor(userId: number): void {
    if (!userId) return
    openRoute('author', { userId })
  }

  return {
    sheetVisible,
    sheetMode,
    sheetPostId,
    sheetRating,
    onLike,
    openComment,
    openRate,
    onCommentCreated,
    onRatingUpdated,
    openAuthor,
  }
}
