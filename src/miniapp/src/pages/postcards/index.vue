<template>
  <view class="page">
    <view v-if="loading" class="section">正在读取明信片…</view>
    <view v-else-if="error" class="section">
      {{ error }}
      <button @tap="load">重新加载</button>
    </view>
    <view v-else-if="card" class="section">
      <image v-if="card.backgroundUrl && !broken" class="photo" mode="widthFix"
        :src="absoluteMediaUrl(card.backgroundUrl)" @error="broken = true" />
      <view v-if="!broken && card.backgroundAttribution" class="section__desc">{{ card.backgroundAttribution }}</view>
      <text class="section__title">{{ card.title }}</text>
      <view>{{ card.weekStartDate }} 至 {{ card.weekEndDate }}</view>
      <view class="letter">{{ card.body }}</view>
      <view>{{ card.postCount }} 条动态 <text v-if="card.topTags.length">· {{ card.topTags.join(' · ') }}</text></view>
      <button v-if="readFailed" @tap="readCard(card)">已读状态未同步，点击重试</button>
    </view>
    <template v-else-if="!id">
      <view v-if="generating" class="section">上周的明信片正在生成 <button @tap="load">刷新</button></view>
      <view v-if="!items.length && !generating" class="section">
        <text class="section__title">还没有记忆明信片</text>
        发布公开动态，下周再来回顾吧。
      </view>
      <view v-for="item in items" :key="item.id" class="section" @tap="openRoute('postcards', { id: item.id })">
        <text class="section__title">{{ item.read ? '' : '未读 · ' }}{{ item.title }} ›</text>
        <view>{{ item.weekStartDate }} 至 {{ item.weekEndDate }}</view>
      </view>
    </template>
    <button v-if="id" @tap="backToList">查看全部明信片</button>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { historyCards, latest, markRead, type Postcard } from '@/api/postcards'
import { absoluteMediaUrl } from '@/config/env'
import { openRoute, requireLogin } from '@/utils/navigate'
import { authStore } from '@/stores/auth'

const id = ref(0)
const items = ref<Postcard[]>([])
const card = computed(() => items.value.find(item => item.id === id.value))
const loading = ref(true)
const generating = ref(false)
const error = ref('')
const readFailed = ref(false)
const broken = ref(false)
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
  broken.value = readFailed.value = false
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
.photo { width: 100%; }
.letter { white-space: pre-wrap; margin: $space-md 0; line-height: 1.9; }
</style>
