<script setup>
// S06-d 예약 캡처로 추가 (③): 예약 화면 캡처를 올리면 글자를 읽어 장소·날짜·시간을 채워요
// 사진을 올리면 서버(POST /api/plans/capture)가 Gemini로 장소·날짜·시각을 읽어 채워요 (사진은 저장하지 않아요).
// 읽은 값은 사용자가 고친 뒤 "고정 일정으로 넣기"를 눌러야 들어가요 (AI가 읽은 값을 그대로 믿지 않게)
import { computed, ref } from 'vue'
import { readCapture } from '@/api/trips'
import { fitYearToTrip } from '@/utils/captureYear'
import ScanOverlay from '@/components/plan/ScanOverlay.vue'
import { useTripStore } from '@/stores/trip'
import { setAutoAreaFrom } from '@/utils/planArea'
import { fitTripToReserves, isBeforeWhenStep, stretchTripTo } from '@/utils/reserveDates'
import { devMode } from '@/utils/devMode'
import { goBack } from '@/utils/back'
import { todayText } from '@/utils/dates'
import { showToast } from '@/utils/toast'

const store = useTripStore()
const photo = ref('') // 올린 사진 (없으면 올리기 안내)
// 11/12: 예전엔 "잔나비 콘서트 18:30" 가짜 값이 채워져 있어서 사진 없이 눌러도 가짜 일정이 들어갔어요. 이제 빈칸에서 시작해요
const name = ref('')
const time = ref('')
const date = ref('')
const found = ref(null) // 서버가 읽은 결과 (DB 장소를 찾았으면 좌표 있음)
const reading = ref(false)
const readNote = ref('예약 확인 화면을 캡처해서 올려 주세요')
const isFailed = ref(false) // 못 읽었으면 배너를 경고 색으로
const TIME_PATTERN = /^([01]\d|2[0-3]):[0-5]\d$/ // HH:mm
const DATE_PATTERN = /^\d{4}-\d{2}-\d{2}$/ // yyyy-MM-dd
// 이름과 HH:mm 시각이 채워져야 [고정 일정으로 넣기]를 누를 수 있어요 (사진을 못 읽었으면 손으로 적어도 돼요)
const canAdd = computed(() => !reading.value && name.value.trim() !== '' && TIME_PATTERN.test(time.value))
const bannerTitle = computed(() => {
  if (reading.value) return '읽는 중'
  if (isFailed.value) return '사진을 읽지 못했어요'
  return found.value ? '글자를 읽어 아래에 채웠어요' : '캡처를 올리면 글자를 읽어 채워요'
})

// 장소를 어떻게 찾았는지 한 줄 (DB 가게 / 주소 위치만 / 못 찾음)
function placeNote(result) {
  if (result.placeId) return '장소를 지도에서 찾았어요 · 시간이 맞는지 확인해 주세요'
  if (result.lat != null) return '우리 DB에 없는 곳이에요 · 위치가 맞는지 확인해 주세요'
  return '지도에서 장소를 못 찾았어요 · 이름을 확인해 주세요'
}

// 읽은 결과에서 비어 있는 칸 이름 (예: "날짜·시각")
function missingFields(result) {
  const missing = []
  if (!result.name) missing.push('장소')
  if (!result.date) missing.push('날짜')
  if (!result.time) missing.push('시각')
  return missing.join('·')
}
const DAY_MS = 24 * 60 * 60 * 1000 // 하루를 밀리초로
// 날짜 칸 예시: 지금 고른 여행 첫날, 없으면 오늘 (11/23 주형: 고정 예시 2026-11-15가 지난 날짜처럼 보였어요. 시연 계정은 시연 시계 날짜)
const exampleDate = computed(() => store.planStartDate || todayText())

// 읽은 날짜(yyyy-MM-dd)가 여행 며칠째인지 (여행 시작일 기준). 날짜를 못 읽었으면 1일차, 여행 날짜 밖이면 0
function dayOfTrip(readDate) {
  const conditions = store.planConditions || {}
  // 11/13: 지금 고른 날짜(store)를 먼저 봄. 예전 조건(conditions)을 먼저 보면 날짜를 바꾼 뒤에도 옛 날짜로 검사했어요
  const start = store.planStartDate || conditions.startDate
  const end = store.planStartDate ? store.planEndDate || start : conditions.endDate || start
  if (!readDate || !start) return 1
  if (readDate < start || readDate > end) return 0
  return Math.round((new Date(readDate) - new Date(start)) / DAY_MS) + 1
}

// 읽은 날짜를 지금 고른 여행 날짜에 맞춤 (같은 월·일이 여행 안에 있으면 그 해로)
function fitYearToTripDates(readDate) {
  const conditions = store.planConditions || {}
  const start = store.planStartDate || conditions.startDate
  const end = store.planStartDate ? store.planEndDate || start : conditions.endDate || start
  return fitYearToTrip(readDate, start, end)
}

// 토스트 앞 날짜 말: 당일치기면 "11/16 ", 여러 날이면 "2일차 " (11/14: 당일치기인데 "1일차"라고 하던 문제)
function dayLabelOf(day) {
  const conditions = store.planConditions || {}
  const start = store.planStartDate || conditions.startDate
  const end = store.planStartDate ? store.planEndDate || start : conditions.endDate || start
  if (start && start === end) return Number(start.slice(5, 7)) + '/' + Number(start.slice(8, 10)) + ' '
  return start ? day + '일차 ' : ''
}

// 스캔 모션 (11/12): 읽는 중엔 스캔 빛, 다 읽으면 잠깐 초록 체크 + 짧은 진동
const DONE_SHOW_MS = 1200 // 초록 체크를 보여 주는 시간
const VIBRATE_MS = 40 // 다 읽었을 때 진동 길이
const isDoneShown = ref(false)
const scanState = computed(() => {
  if (reading.value) return 'reading'
  return isDoneShown.value ? 'done' : 'idle'
})
function showDone() {
  isDoneShown.value = true
  if (navigator.vibrate) navigator.vibrate(VIBRATE_MS) // 진동이 없는 기기(PC)는 그냥 넘어가요
  setTimeout(() => {
    isDoneShown.value = false
  }, DONE_SHOW_MS)
}

// 고른 사진을 화면에 바로 보여 줘요
function onFile(e) {
  const file = e.target.files && e.target.files[0]
  if (!file) return
  const reader = new FileReader()
  reader.onload = () => {
    photo.value = reader.result
  }
  reader.readAsDataURL(file)
  readFromServer(file)
}

async function readFromServer(file) {
  reading.value = true
  isFailed.value = false
  readNote.value = '글자를 읽는 중이에요…'
  // 앞 사진에서 읽은 값이 남지 않게 비우고 시작
  found.value = null
  name.value = ''
  time.value = ''
  date.value = ''
  try {
    found.value = await readCapture(file, store.planStartDate)
    name.value = found.value.name
    time.value = found.value.time || ''
    date.value = fitYearToTripDates(found.value.date) || '' // 11/16: 연도 없는 캡처는 여행 날짜 안의 같은 월·일로
    readNote.value = placeNote(found.value)
    const missing = missingFields(found.value)
    if (missing) readNote.value = missing + '을(를) 못 읽었어요 · 아래 칸에 직접 적어 주세요'
    showDone()
  } catch (e) {
    isFailed.value = true
    readNote.value = e.message
  } finally {
    reading.value = false
  }
}

// 같은 곳·같은 날·같은 시각 예약이 이미 있는지
function isAlreadyAdded(placeName, reserveTime, day) {
  const fixed = (store.planConditions || {}).fixed || []
  for (const item of fixed) {
    if (item.name === placeName && item.time === reserveTime && (item.day || 1) === day) return true
  }
  return false
}

function moveTripStart(firstDate) {
  const nights = store.planEndDate ? Math.round((new Date(store.planEndDate) - new Date(store.planStartDate)) / DAY_MS) : 0
  store.planStartDate = firstDate
  store.planEndDate = nights ? new Date(new Date(firstDate).getTime() + nights * DAY_MS).toISOString().slice(0, 10) : null
  store.planFromTime = '' // 여행 정보로 돌아가면 그날 기준 시간으로 다시 채워요 (PlanAiView setDefaultTimes)
}

function add() {
  const placeName = name.value.trim() || '예약한 곳'
  if (!TIME_PATTERN.test(time.value)) return showToast('시간을 HH:mm으로 적어 주세요')
  if (date.value && !DATE_PATTERN.test(date.value)) return showToast('날짜를 ' + exampleDate.value + '처럼 적어 주세요')
  // 예전엔 날짜를 버려서 2일차 예약도 1일차에 들어갔어요 (11/11 주형). 손으로 고친 날짜도 그대로 써요
  // 11/20: 날짜를 고르기 전(꼭 갈 곳 칸)에 넣는 예약이면 그 날짜가 들어가게 여행 기간을 늘려요 (2일차 예약이 막히던 문제, utils/reserveDates.js)
  if (isBeforeWhenStep(store) && date.value && !stretchTripTo(store, date.value)) return showToast('여행은 30일까지 만들 수 있어요 · 예약 날짜를 확인해 주세요')
  if (!isBeforeWhenStep(store) && dayOfTrip(date.value) === 0 && !((store.planConditions || {}).fixed || []).length && date.value) moveTripStart(date.value)
  const day = dayOfTrip(date.value)
  if (day === 0) return showToast('예약 날짜가 여행 날짜 밖이에요 · 여행 날짜를 확인해 주세요')
  if (isAlreadyAdded(placeName, time.value, day)) return showToast('이미 넣은 예약이에요') // 11/13: 같은 캡처를 두 번 올리면 두 줄이 되던 문제
  if (found.value && found.value.lat != null) {
    store.addDraftPlace({ id: found.value.placeId, name: placeName, address: found.value.address, lat: found.value.lat, lng: found.value.lng }, true, time.value, day)
  }
  // 여행 정보 화면에서 먼저 왔으면 조건이 아직 없어서 새로 만듦 (여행 정보의 다음 버튼이 이 값을 그대로 이어 씀)
  const conditions = store.planConditions || {}
  const fixed = conditions.fixed || []
  store.planConditions = { ...conditions, fixed: [...fixed, { name: placeName, time: time.value, day }] }
  // 11/29 시연 계정: 언제 만들든 가장 이른 예약 날 = 1일차가 되게 여행 기간을 예약에 맞춤 (예전 날짜가 남아 7·8일차가 되던 문제)
  if (devMode.isOn && isBeforeWhenStep(store)) fitTripToReserves(store)
  if (found.value) setAutoAreaFrom(store, { address: found.value.address, lat: found.value.lat, lng: found.value.lng })
  showToast(dayLabelOf(dayOfTrip(date.value) || day) + placeName + ' ' + time.value + ' 고정했어요')
  goBack('/plan/info')
}
</script>

<template>
  <div class="scr scr-ReserveCapture">
    <div class="app app--white">
      <header class="topbar">
        <button type="button" class="iconbtn" aria-label="뒤로가기" @click="goBack('/plan/info')"><i class="ic ic--l i-back" aria-hidden="true"></i></button>
        <h1 class="topbar__title">예약 캡처로 추가</h1>
      </header>

      <div class="scroll" style="padding-top: 4px; gap: 16px; bottom: 102px">
        <label class="rc-drop" for="rc-file">
          <img v-if="photo" class="rc-img" :src="photo" alt="올린 예약 캡처" />
          <ScanOverlay v-if="photo" :state="scanState" />
          <span v-else class="rc-shot" aria-label="캡처 올리기 안내">
            <i class="ic i-camera" aria-hidden="true"></i>
            <b>예약 확인 화면을 올려 주세요</b>
            <span class="t-cap">예약 문자 · 앱 예약 내역 캡처</span>
            <span class="t-cap">장소 · 날짜 · 시각을 읽어요</span>
            <span class="t-cap">예약이 여러 개면 첫 번째만 읽어요 · 나머지는 다시 올려 주세요</span>
            <!-- 11/13: 사진이 어디로 가는지 미리 알림 (개인정보) -->
            <span class="t-cap rc-privacy"><i class="ic ic--s i-info" aria-hidden="true"></i>사진은 글자를 읽으려고 Google AI(Gemini)로 보내요 · 우리 서버엔 저장하지 않아요 · 이름·전화번호가 보이면 가리고 올려 주세요</span>
          </span>
          <span class="btn btn--secondary btn--sm rc-up"><i class="ic ic--s i-camera" aria-hidden="true"></i>{{ photo ? '다른 사진' : '캡처 올리기' }}</span>
          <input id="rc-file" type="file" accept="image/*" class="rc-file" @change="onFile" />
        </label>

        <div class="banner" :class="isFailed ? 'banner--warning' : found ? 'banner--success' : 'banner--info'">
          <i class="ic" :class="isFailed ? 'i-warning' : found ? 'i-success' : 'i-info'" aria-hidden="true"></i>
          <span class="banner__body"><span class="t-strong">{{ bannerTitle }}</span><span class="t-cap">{{ readNote }}</span></span>
        </div>

        <p v-if="found" class="t-cap rc-multi">예약이 여러 개면 첫 번째만 읽어요 · 나머지는 다시 올려 주세요</p>

        <div class="field"><label class="field__label" for="rc-name">장소</label><div class="field__box"><input id="rc-name" v-model="name" type="text" /></div></div>
        <div style="display: grid; grid-template-columns: 1fr 1fr; gap: 12px">
          <div class="field"><label class="field__label" for="rc-date">날짜</label><div class="field__box"><input id="rc-date" v-model="date" type="text" inputmode="numeric" maxlength="10" :placeholder="exampleDate" /></div></div>
          <div class="field"><label class="field__label" for="rc-time">도착할 시간</label><div class="field__box"><input id="rc-time" v-model="time" type="text" inputmode="numeric" maxlength="5" placeholder="19:00" /></div></div>
        </div>
      </div>

      <div class="cta cta--white">
        <button type="button" class="btn btn--primary btn--lg btn--block" :disabled="!canAdd" @click="add"><i class="ic i-lock" aria-hidden="true"></i>고정 일정으로 넣기</button>
      </div>
    </div>
  </div>
</template>

<style>
.scr-ReserveCapture .rc-up{position:absolute;right:10px;bottom:10px}
.scr-ReserveCapture .rc-file{position:absolute;width:1px;height:1px;opacity:0}
.scr-ReserveCapture .field{min-width:0}
.scr-ReserveCapture .rc-drop{position:relative;display:flex;align-items:center;justify-content:center;height:260px;border-radius:var(--radius-lg);background:var(--surface-sunken);border:1.5px dashed var(--line-strong);cursor:pointer;overflow:hidden;transition:border-color .15s}
.scr-ReserveCapture .rc-drop:hover{border-color:var(--navy)}
.scr-ReserveCapture .rc-img{max-width:100%;max-height:100%;object-fit:contain}
.scr-ReserveCapture .rc-multi{margin-top:-8px}
.scr-ReserveCapture .rc-shot{display:flex;flex-direction:column;align-items:center;gap:4px;font-size:15px;color:var(--ink);text-align:center}
.scr-ReserveCapture .rc-privacy{display:flex;gap:4px;align-items:flex-start;margin-top:6px;color:var(--ink-muted, var(--ink));text-align:left}
</style>
