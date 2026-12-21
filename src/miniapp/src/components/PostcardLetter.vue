<template>
  <view class="delivery">
    <view class="envelope envelope--back" aria-hidden="true" />
    <view class="envelope envelope--lid" aria-hidden="true">
      <view class="flap">
        <image class="city" mode="scaleToFill" src="/static/campus/shenzhen-letter.jpg" />
        <view class="lining" />
      </view>
      <image class="seal" mode="aspectFit" src="/static/campus/mail-seal.png" />
    </view>
    <view class="envelope envelope--front" aria-hidden="true">
      <view class="pocket">
        <image class="city" mode="scaleToFill" src="/static/campus/shenzhen-letter.jpg" />
        <view class="fold" />
      </view>
    </view>

    <view class="print">
      <view class="paper">
        <image class="scenery" mode="aspectFill" src="/static/campus/lake.jpg" aria-hidden="true" />
        <image v-if="card.backgroundUrl && !broken" class="scenery" mode="aspectFill"
          :src="absoluteMediaUrl(card.backgroundUrl)" @error="broken = true" />
        <view class="glint" aria-hidden="true" />
      </view>
    </view>
    <view class="message">
      <view class="postmark" aria-hidden="true">
        <view class="postmark__lines" />
        <view class="postmark__ring">
          <text>拾光圈</text>
          <text class="postmark__day">{{ card.weekEndDate.slice(5).replace('-', '.') }}</text>
          <text>校园邮局</text>
        </view>
      </view>
      <text v-if="card.backgroundUrl && !broken && card.backgroundAttribution" class="credit">{{ card.backgroundAttribution }}</text>
      <text class="dateline">{{ card.weekStartDate }} 至 {{ card.weekEndDate }}</text>
      <text class="subject">{{ card.title }}</text>
      <view class="letter">{{ card.body }}</view>
      <view class="postscript">
        <text>{{ card.postCount }} 条动态</text>
        <text v-for="tag in card.topTags" :key="tag">#{{ tag }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import type { Postcard } from '@/api/postcards'
import { absoluteMediaUrl } from '@/config/env'

defineProps<{ card: Postcard }>()
const broken = ref(false)
</script>

<style scoped>
.delivery {
  --opening: 3.2s;
  position: relative;
  isolation: isolate;
  margin: 0 auto;
  width: 100%;
  max-width: 530px;
  color: #15373a;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

/* 信封前后两层分开，封舌翻过直角后退到相片背面。 */
.envelope {
  position: absolute;
  top: 0;
  left: 2%;
  width: 96%;
  padding-top: 57.6%;
  margin-top: 23%;
  border-radius: 5px;
  pointer-events: none;
  opacity: 0;
  perspective: 940px;
  perspective-origin: 50% 0;
  animation: slide-envelope var(--opening) both;
}

.envelope--back {
  background: linear-gradient(180deg, #c6b497, #f7efdf 75%);
  box-shadow: 0 1px 0 #c1b7a2, 0 2px 0 #fffefa, 0 4px 7px rgba(42, 45, 33, .15),
    0 21px 30px -10px rgba(39, 63, 58, .29);
}

.envelope--lid {
  animation-name: slide-envelope, turn-layer;
  animation-duration: var(--opening), var(--opening);
}
.envelope--front { z-index: 3; }

.flap, .pocket, .lining {
  position: absolute;
  inset: 0;
  border-radius: 5px;
}

/* 同一张画以相同边距印在两层纸上，沿折痕裁切，不随屏宽错位。 */
.city {
  display: block;
  position: absolute;
  width: 94%;
  height: 90%;
  top: 5%;
  left: 3%;
  border-radius: 3px;
}

.flap {
  transform-origin: 50% 0;
  clip-path: polygon(0 0, 100% 0, 100% 3%, 52% 53%, 48% 53%, 0 3%);
  background: #fffdf6;
  animation: lift-flap var(--opening) both;
}

.flap::after, .fold {
  content: '';
  position: absolute;
  inset: 0;
  background:
    linear-gradient(to top right, transparent 49%, rgba(255, 254, 239, .95) 49.5% 50.5%, transparent 51%) left 6% / 50% 52% no-repeat,
    linear-gradient(to top left, transparent 49%, rgba(255, 254, 239, .95) 49.5% 50.5%, transparent 51%) right 6% / 50% 52% no-repeat;
}

.lining {
  background: repeating-linear-gradient(45deg, transparent 0 4px, rgba(133, 113, 72, .07) 4px 5px),
    linear-gradient(#c8bca0, #f9f4e7 10%, #ece0c6 54%);
  animation: inside-flap var(--opening) both;
}

.pocket {
  overflow: hidden;
  background: #fffdf6;
  clip-path: polygon(0 0, 50% 47%, 100% 0, 100% 100%, 0 100%);
}

.pocket::before {
  content: '';
  position: absolute;
  inset: 0;
  z-index: 1;
  background: linear-gradient(to top right, transparent 43%, rgba(40, 38, 25, .23) 49%, transparent 50%) left top / 50% 56% no-repeat,
    linear-gradient(to top left, transparent 43%, rgba(40, 38, 25, .23) 49%, transparent 50%) right top / 50% 56% no-repeat;
}

.fold {
  transform: scaleY(-1);
  opacity: .52;
}

.seal {
  position: absolute;
  left: 50%;
  top: 52%;
  transform: translate(-50%, -50%);
  width: 15%;
  height: 25%;
  filter: drop-shadow(0 3px 3px rgba(39, 43, 31, .35));
  animation: unseal var(--opening) both;
}

.print, .message {
  position: relative;
  z-index: 2;
  background: #fff;
  box-shadow: 0 10px 26px -9px rgba(21, 55, 58, .16);
}

.print {
  padding-top: 54%;
  border-radius: 6px 6px 0 0;
  transform-origin: center top;
  animation: pull-photo var(--opening) both;
}

.paper {
  position: absolute;
  inset: 10px 10px 8px;
  overflow: hidden;
  border-radius: 6px;
  background: #e5f3f1;
}

.paper::after {
  content: '';
  position: absolute;
  inset: 5px;
  border: 1px solid rgba(255, 255, 244, .72);
  border-radius: 4px;
}

.scenery {
  display: block;
  position: absolute;
  top: 0;
  left: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.glint {
  position: absolute;
  inset: 0;
  background: linear-gradient(112deg, transparent 30%, rgba(255, 255, 255, .36), transparent 68%);
  transform: translateX(100%);
  animation: paper-light var(--opening) both;
}

.message {
  padding: 22px 20px 18px;
  border-radius: 0 0 12px 12px;
  animation: show-letter var(--opening) both;
}

.credit, .dateline {
  display: block;
  padding-right: 72px;
  font-size: 12px;
  color: #536e70;
  font-variant-numeric: tabular-nums;
}

.credit { margin-bottom: 5px; font-size: 11px; }
.subject {
  display: block;
  margin-top: 10px;
  padding-right: 54px;
  font: 700 23px/1.45 'Songti SC', STSong, SimSun, serif;
  letter-spacing: .6px;
}

.letter {
  margin: 14px 0 18px;
  white-space: pre-wrap;
  font-size: 15px;
  line-height: 1.95;
  color: #315255;
}

.postscript {
  display: flex;
  flex-wrap: wrap;
  gap: 5px 12px;
  padding-top: 14px;
  border-top: 1px dashed #c7ddda;
  color: #116e69;
  font-size: 13px;
}

.postmark {
  position: absolute;
  right: 15px;
  top: -9px;
  color: #116e69;
  transform: rotate(12deg);
  animation: stamp-ink var(--opening) both;
}

.postmark__ring {
  position: relative;
  width: 58px;
  height: 58px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  border: 3px double currentColor;
  background: #fbfffd;
  font-size: 9px;
  line-height: 1.4;
  letter-spacing: 1px;
}

.postmark__day {
  padding: 0 4px;
  font: 700 13px/1.4 Georgia, serif;
  border-top: 1px solid;
  border-bottom: 1px solid;
}

.postmark__lines {
  position: absolute;
  width: 30px;
  height: 13px;
  top: 24px;
  left: -19px;
  border-block: 1px solid;
  background: linear-gradient(currentColor, currentColor) center/100% 1px no-repeat;
  opacity: .65;
}

@keyframes slide-envelope {
  0% { opacity: 0; transform: translateY(12%) rotate(7deg) scale(.92); }
  12%, 33% { opacity: 1; transform: rotate(3deg); }
  46%, 56% { opacity: 1; transform: none; }
  68% { opacity: 1; transform: translateY(29%) rotate(1deg); }
  79%, 100% { opacity: 0; transform: translateY(72%) rotate(4deg) scale(.96); }
}
@keyframes turn-layer {
  0%, 46% { z-index: 4; }
  46.1%, 100% { z-index: 1; }
}
@keyframes unseal {
  0%, 32% { opacity: 1; transform: translate(-50%, -50%); }
  40%, 100% { opacity: 0; transform: translate(-50%, -68%) rotate(-12deg) scale(1.2); }
}
@keyframes lift-flap {
  0%, 38% { transform: rotateX(0); }
  46% { transform: rotateX(90deg); }
  55%, 100% { transform: rotateX(173deg); }
}
@keyframes inside-flap {
  0%, 46% { opacity: 0; }
  46.1%, 100% { opacity: 1; }
}
@keyframes pull-photo {
  0%, 45% { opacity: 0; transform: translateY(52%) scale(.88); }
  51% { opacity: 1; transform: translateY(52%) scale(.88); }
  72% { transform: translateY(-2%) scale(.96) rotate(-3deg); }
  84%, 100% { opacity: 1; transform: none; }
}
@keyframes paper-light {
  0%, 64% { transform: translateX(-100%); }
  86%, 100% { transform: translateX(100%); }
}
@keyframes show-letter {
  0%, 73% { opacity: 0; transform: translateY(-14px); }
  90%, 100% { opacity: 1; transform: none; }
}
@keyframes stamp-ink {
  0%, 86% { opacity: 0; transform: rotate(2deg) scale(1.55); }
  96% { opacity: 1; transform: rotate(12deg) scale(.94); }
  100% { opacity: 1; transform: rotate(12deg); }
}
@media (prefers-reduced-motion: reduce) {
  .envelope, .flap, .lining, .seal, .print, .glint, .message, .postmark { animation: none; }
}
</style>
