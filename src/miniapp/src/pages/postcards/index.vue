<template>
  <view class="page mailbox">
    <AppHeader v-if="!id" eyebrow="每周回望" title="记忆明信片" description="把校园里分享过的片刻，收进一封周记。" />
    <view v-if="loading" class="section">正在读取明信片…</view>
    <view v-else-if="error" class="section">
      {{ error }}
      <AppButton type="secondary" @click="load">重新加载</AppButton>
    </view>
    <view v-else-if="card" class="reading">
      <PostcardLetter :key="card.id" :card="card" />
      <AppButton v-if="readFailed" type="secondary" @click="readCard(card)">已读状态未同步，点击重试</AppButton>
    </view>
    <template v-else-if="!id">
      <view v-if="generating" class="section">上周的明信片正在生成 <AppButton type="secondary" @click="load">刷新</AppButton></view>
      <view v-if="!items.length && !generating" class="section">
        <text class="section__title">还没有记忆明信片</text>
        发布公开动态，下周再来回顾吧。
      </view>
      <button v-for="item in items" :key="item.id" class="mail" @tap="openRoute('postcards', { id: item.id })">
        <image class="mail__icon" src="/static/campus/mail.svg" />
        <view class="mail__body">
          <text class="mail__title">{{ item.title }}</text>
          <text class="mail__date">{{ item.weekStartDate }} 至 {{ item.weekEndDate }}</text>
        </view>
        <text v-if="!item.read" class="mail__badge">未读</text>
        <text aria-hidden="true">›</text>
      </button>
    </template>
    <AppButton v-if="id" type="ghost" @click="backToList">查看全部明信片</AppButton>
  </view>
</template>

<script setup lang="ts">
import AppHeader from '@/components/AppHeader.vue'
import AppButton from '@/components/AppButton.vue'
import PostcardLetter from '@/components/PostcardLetter.vue'
import { ref, computed } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { historyCards, latest, markRead, type Postcard } from '@/api/postcards'
import { openRoute, requireLogin } from '@/utils/navigate'
import { authStore } from '@/stores/auth'

const id = ref(0)
const items = ref<Postcard[]>([])
const card = computed(() => items.value.find(item => item.id === id.value))
const loading = ref(true)
const generating = ref(false)
const error = ref('')
const readFailed = ref(false)
let version = 0

onLoad(query => { id.value = Number(query?.id) || 0 })
onShow(load)

function backToList() {
  if (getCurrentPages().slice(-2)[0]?.route === 'pages/postcards/index') uni.navigateBack()
  else openRoute('postcards', {}, { replace: true })
}

async function readCard(item: Postcard) {
  readFailed.value = false
  try {
    item.read = (await markRead(item.id)).read
    readFailed.value = !item.read
  } catch {
    readFailed.value = true
  }
}

async function load() {
  const request = ++version
  items.value = []
  loading.value = true
  error.value = ''
  readFailed.value = false
  if (!requireLogin()) return
  const token = authStore.token
  try {
    const recent = id.value ? null : await latest().catch(() => null)
    if (token !== authStore.token || request !== version) return
    generating.value = !!recent?.generating
    const response = await historyCards()
    if (token !== authStore.token || request !== version) return
    items.value = response.items
    if (!id.value && !recent && !items.value.length) error.value = '暂时无法读取明信片'
    if (id.value && !card.value) error.value = '这张明信片已不可用'
    if (card.value && !card.value.read) void readCard(card.value)
  } catch {
    if (request === version) error.value = '暂时无法读取明信片'
  } finally {
    if (request === version) loading.value = false
  }
}
</script>

<style scoped lang="scss">
.page.mailbox { max-width: 562px; }
.reading { margin: $space-lg 0; }
.mail {
  @include button-reset;
  @include card($space-md);
  display: flex;
  align-items: center;
  gap: $space-md;
  margin-bottom: $space-md;
  line-height: $line-height-base;
  color: $text-secondary;
  text-align: left;

  &__icon { width: 52rpx; height: 52rpx; flex: none; }
  &__body { min-width: 0; flex: 1; }
  &__title { display: block; color: $text-primary; font-size: $font-size-subtitle; font-weight: $font-weight-bold; overflow-wrap: anywhere; }
  &__date { display: block; font-size: $font-size-caption; }
  &__badge { font-size: $font-size-caption; color: $brand-primary; background: $brand-primary-light; padding: 4rpx $space-sm; border-radius: $radius-pill; }
}
</style>
