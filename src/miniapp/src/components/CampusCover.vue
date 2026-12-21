<template>
  <view class="cover" :class="'cover--' + scene">
    <view class="landscape">
      <image class="art" :src="'/static/campus/' + scene + '.jpg'" mode="heightFix" />
    </view>
    <view class="haze" />
    <view class="caption">
      <!-- #ifdef H5 -->
      <view v-if="scene === 'rank'" class="back" role="button" aria-label="返回" @tap="back">
        <image class="back__icon" src="/static/campus/arrow.png" />
      </view>
      <!-- #endif -->
      <view class="title">{{ title }}<image v-if="scene === 'szu'" class="spark" src="/static/campus/spark.png" /></view>
      <text class="subtitle">{{ subtitle }}</text>
    </view>
    <view class="tools"><slot /></view>
  </view>
</template>

<script setup lang="ts">
import { openRoute } from '@/utils/navigate.ts'

defineProps<{ scene: 'szu' | 'search' | 'rank'; title: string; subtitle: string }>()

function back(): void {
  if (getCurrentPages().length > 1) uni.navigateBack()
  else openRoute('square')
}
</script>

<style lang="scss" scoped>
@import '../styles/campus.scss';
.cover {
  position: relative;
  height: 50vw;
  min-height: 160px;
  max-height: 250px;
  background: #def6ff;
  margin-bottom: 23px;
}
// 三幅全景的主体均在右半幅。手机裁去左侧延展区，宽屏随容器展示更多天空。
.landscape, .haze { position: absolute; inset: 0; }
.landscape { display: flex; justify-content: flex-end; overflow: hidden; }
.art { flex: none; height: 100%; }
.haze { background: radial-gradient(ellipse 48% 60% at 10% 24%, rgba(238,252,255,.96) 12%, rgba(238,252,255,.68) 48%, transparent 85%); }
.cover--search .haze {
  background: radial-gradient(ellipse 226px 126px at 48px 54px, #effbff 10%, rgba(239,251,255,.93) 40%, transparent 80%);
}
.caption {
  position: absolute;
  top: 13%;
  left: 5.5%;
  padding: 10px 14px 11px;
  border: 1px solid rgba(21, 55, 58, 0.08);
  border-radius: 16px;
  background: linear-gradient(112deg, rgba(255,255,255,.92), rgba(255,255,255,.62));
  box-shadow: 0 8px 22px rgba(21, 55, 58, .08);
}
.title { width: fit-content; position: relative; font-weight: 900; font-size: 30px; line-height: 1.32; letter-spacing: 1px; color: $ink; }
.spark { position: absolute; width: 21px; height: 21px; top: -5px; right: -21px; }
.subtitle { display: block; margin-top: 4px; color: #24494b; font-size: 13px; font-weight: 600; letter-spacing: .4px; }
.tools { position: absolute; left: $gutter; right: $gutter; bottom: -17px; }
.cover--rank {
  background: #fff3d4;
  .title { font-size: 25px; }
  .caption { top: 7%; }
  .tools { bottom: -16px; }
  .haze { background: radial-gradient(ellipse 35% 70% at 4% 39%, #fff3d4 26%, rgba(255,243,212,.82) 58%, transparent 98%); }
}
.back { margin: -3px 0 4px -6px; width: 32px; height: 32px; display: flex; align-items: center; justify-content: center; border-radius: 50%; background: rgba(255,255,255,.84); }
.back__icon { height: 18px; width: 18px; }
@media (max-width: 359px) {
  .cover--szu .haze { background: radial-gradient(ellipse 154px 90px at 52px 50px, #effbff 18%, rgba(239,251,255,.86) 50%, transparent 90%); }
  .title { font-size: 27px; }
  .cover--rank .title { font-size: 22px; }
  .subtitle { font-size: $small; }
}
@media (min-width: 760px) {
  .cover { border-radius: 25px; overflow: hidden; margin-bottom: 12px; }
  .cover .title { font-size: 38px; }
  .cover .caption { left: 34px; top: 33px; padding: 14px 18px 15px; }
  .cover--rank .caption { top: 16px; }
  .subtitle { font-size: 15px; }
  .tools { left: 30px; right: auto; width: 55%; bottom: 28px; }
  .cover--rank .tools { width: 48%; bottom: 18px; }
}
</style>
