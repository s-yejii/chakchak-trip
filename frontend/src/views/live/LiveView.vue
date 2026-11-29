<script setup>
// S13-a 여행 중 화면 (프로토타입 S13-a·S13-a2를 진짜 데이터로)
//   진행 중(ongoing)인 여행 + 지금 GPS로 POST /live/track·/live/status를 불러 그려요 (개발자 모드에서는 가짜 GPS도)
//   고정 칸 = 시각이 정해진 예약 칸 (식당 예약, KTX 등). 지도에는 자물쇠 핀
// 화면 구성
//   지도 핀: 다녀온 곳(체크), 지금 있는 곳, 남은 곳, 고정 칸(자물쇠), 검색 결과
//   지도 길: 지금 위치 → 다음 장소 진짜 길 (서버 status.next: TMAP·ODsay 길찾기)
//     대중교통·차는 실선, 걷기는 동그라미 점
//     직선은 그리지 않아요 (길찾기 실패 추정선도, 남은 장소끼리 잇는 점선도)
//   아래 시트: 지금 있는 곳을 떠날 시각(도착 기록 + 머무는 시간) 또는 다음 장소까지 남은 시간, 고정 칸 여유
// 늦으면: 위쪽 알림 띠 → 지연 화면, 아래 버튼 [대안 보기]
//   알림 띠는 같은 종류면 10분에 한 번만 펼쳐요 (다른 화면에 갔다 와도 또 펼쳐지지 않게, utils/alertMemory)
//   알약 = 접힌 알림 (왼쪽 위 작은 둥근 버튼: 늦으면 "+N분", 아니면 "알림"). 누르면 다시 펼쳐요
// 진행 중인 여행이 없거나 위치를 못 받으면 가짜 화면 대신 안내 문구를 보여 줘요
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useLiveTrip } from '@/utils/useLiveTrip'
import { imageFor } from '@/utils/mapView'
import { toDuration, toMinutes, toTime } from '@/utils/time'
import { showToast } from '@/utils/toast'
import { prepareShare, shareTrip } from '@/utils/tripShare'
import { goBack } from '@/utils/back'
import { rememberAlert, shouldOpenAlert } from '@/utils/alertMemory'
import { finishTrip, getTripPhotos, skipStop, updateStop } from '@/api/trips'
import { chatKey, clearChat } from '@/utils/askChat'
import { loadPhoto } from '@/utils/placePhoto'
import BottomSheet from '@/components/common/BottomSheet.vue'
import AppNoti from '@/components/common/AppNoti.vue'
import PageMessage from '@/components/common/PageMessage.vue'
import NotiBell from '@/components/member/NotiBell.vue'
import KakaoMap from '@/components/common/KakaoMap.vue'
import LiveCards from '@/components/live/LiveCards.vue'
import DevDot from '@/components/live/DevDot.vue'
import DemoDrive from '@/components/live/DemoDrive.vue'
import TripEndSheet from '@/components/live/TripEndSheet.vue'
import LostFixedCard from '@/components/live/LostFixedCard.vue'
import HangangBusOption from '@/components/plan/HangangBusOption.vue' // ③의 출발 전 한강버스 제안
import { closeLiveNotice, liveBanner, removeLiveNotices, showLiveNotice } from '@/utils/liveBanner'
import { daysBetween, todayText } from '@/utils/dates'
import { devMode, isFakeGps, setFakeGps } from '@/utils/devMode'
import { isBoardingPlace, missTrainTitle } from '@/utils/departure'
import SegSheet from '@/components/live/SegSheet.vue'
import AskPanel from '@/components/live/AskPanel.vue'
import InsertSlotSheet from '@/components/live/InsertSlotSheet.vue'
import SimilarSearch from '@/components/live/SimilarSearch.vue'
import LiveTour from '@/components/live/LiveTour.vue'
import { isTourDone, markTourDone } from '@/utils/liveTour'
import LinkAddSheet from '@/components/live/LinkAddSheet.vue'
import { useReplanStore } from '@/stores/replan'
import { boatFixedId, demoRide, demoRoute, demoStops, restAsk } from '@/utils/demoRoute'

const MUTE_AGAIN_MIN = 10 // "그냥 갈게요" 뒤 이만큼 더 늦어지면 다시 알림
const LEG_MODE = { walk: 'walk', transit: 'subway', car: 'taxi' } // 서버 이동 수단 → 카드 칩 아이콘
const MODE_LABEL = { walk: '도보', transit: '대중교통', car: '택시' }

const router = useRouter()
const replan = useReplanStore()
const live = useLiveTrip()
const isDemo = ref(isFakeGps() && !devMode.isFlow) // 가짜 GPS 걷기 모드. 개발자 모드(= 시연 계정)에서만 켤 수 있어요 (?demo=1로는 못 켬). "일정대로 흐르기"면 DemoDrive가 위치를 옮겨서 안 써요

// 시연 계정이 "일정대로 흐르기"(DemoDrive가 위치를 옮김)면 진짜 GPS를 켜지 않아요
//   이 PC의 진짜 위치(학원, 라크라센터)가 먼저 잡히면, 대안 적용 뒤 돌아올 때 점이 학원으로 갔다가 순간이동해서요
const isNoRealGps = () => isFakeGps() && devMode.isFlow
onMounted(() => live.start(isDemo.value, isNoRealGps()))
onUnmounted(() => live.stop())

const mapRef = ref(null)
const status = computed(() => live.status.value)
const isReady = computed(() => live.phase.value === 'ready' && status.value !== null)

const selected = ref(null) // 고른 카드·핀 (칸 id)
const cardFocus = ref(null) // 지도 핀을 눌렀을 때 { no: 칸 id, at: 누른 시각 } → 아래 카드 줄이 그 카드를 가운데로
const previewId = ref(null) // 지도가 잠깐 보여 주는 칸 (이름표)
const info = ref(null) // 정보창을 연 다녀온 곳 { id, x, y }
const segCard = ref(null) // 이동 칩을 누른 카드
// 위쪽 알림 띠는 한 번에 한 장만 보여요 (겹치면 뭐가 뭔지 몰라서)
//   저절로 사라지지 않고, 발표자가 위로 밀거나 눌러야 닫혀요
//   새 알림은 줄 맨 뒤에 서서, 앞 알림을 닫으면 이어서 보여요 (utils/liveBanner.js)
// 자동 일정 조정 안내: 서버가 늦게 떠난 걸 보고 뒤 일정을 밀거나 줄였으면 알림 띠에 한 장 넣어요 (닫을 때까지)
watch(() => (status.value && status.value.adjust ? status.value.adjust.key : null), (key) => {
  if (!key) return
  const adjust = status.value.adjust
  showLiveNotice({ key: adjust.key, title: adjust.title, body: adjust.text, warn: false, icon: 'i-route', at: status.value.now })
})
const asking = ref(false) // AI 채팅
const adding = ref(false) // 지도 아래 검색 패널이 열렸는지 (지금은 비슷한 가게 찾기)
const nearPlaces = ref([]) // 검색 패널 결과 (지도 핀)
const askFound = ref(null) // AI에게 묻기로 찾은 결과 { places, band, ... } (없으면 null)
const askPickedId = ref(null) // 지도에서 누른 AI 결과 장소 id
const nearRadius = ref(null)
const nearCenter = ref(null) // 원 중심 (없으면 지금 위치)
const nearPickedId = ref(null)
const mePoint = ref(null) // 지도 위 내 위치 px (AI 패널 위치에 씀)
const isMapFailed = ref(false)
const isFinishing = ref(false)
const fabOpen = ref(false) // + 버튼 메뉴
const linkOpen = ref(false) // 링크로 장소 추가

// 여행 칸 (id → 칸): state(skipped)·arrivedAt·departedAt을 봐요
const tripStopMap = computed(() => {
  const map = {}
  if (!live.trip.value) return map
  for (const stop of live.trip.value.stops) map[stop.id] = stop
  return map
})

// 오늘 칸 (뺀 칸은 지도·카드에서 숨김)
const stops = computed(() => {
  if (!isReady.value) return []
  // 순서: 다녀온 곳·지금 있는 곳은 실제 도착 순, 남은 곳은 서버 순서
  //   (계획보다 일찍 다녀온 곳이 있어도 번호가 꼬이지 않게)
  const visited = []
  const remaining = []
  for (const stop of status.value.stops) {
    const tripStop = tripStopMap.value[stop.id]
    if (tripStop && tripStop.state === 'skipped') continue
    const item = { ...stop, arrivedAt: tripStop ? tripStop.arrivedAt : null, departedAt: tripStop ? tripStop.departedAt : null }
    if (stop.reach === 'done' || stop.reach === 'here') visited.push(item)
    else remaining.push(item)
  }
  visited.sort((a, b) => (a.reach === 'here') - (b.reach === 'here') || (toClock(a.arrivedAt) || a.time).localeCompare(toClock(b.arrivedAt) || b.time))
  const list = [...visited, ...remaining]
  for (let i = 0; i < list.length; i++) list[i].no = i + 1
  return list
})
const currentStop = computed(() => stops.value.find((stop) => stop.reach === 'here') || null)
const remainingStops = computed(() => stops.value.filter((stop) => stop.reach !== 'done' && stop.reach !== 'here'))
const nextStop = computed(() => remainingStops.value[0] || null)
// ③의 한강버스 카드: 지금 칸에 있고 다음이 고정 칸이면 출발 전에 띄워요
//   카드가 서버에 물어서 '시간이 남을 때'만 보여요
//   [그냥 지하철]을 누르면 그 예약에는 다시 안 띄워요 (skippedBoatIds)
const skippedBoatIds = ref([])
const boatFor = computed(() => {
  const next = nextStop.value
  if (!currentStop.value || !next || !next.fixed || !next.time || !live.position.value || skippedBoatIds.value.includes(next.id)) return null
  return next
})
const boatFrom = computed(() => live.position.value || { lat: 0, lng: 0 }) // 출발점 = 지금 위치 (boatFor가 있을 땐 늘 있음)
// 지금 있는 곳·남은 일정의 장소 id: 검색 결과 카드에서 이미 일정에 있는 곳은 [일정에 넣기] 대신 '일정에 있어요'
const plannedPlaceIds = computed(() => {
  const ids = []
  for (const stop of stops.value) {
    if (stop.reach !== 'done' && stop.placeId) ids.push(stop.placeId)
  }
  return ids
})

// 이동 중 = 장소를 떠나 다음 장소로 가는 길
//   지도가 내 위치를 크게 확대해 따라가고, 내 위치 점에 진행 방향 화살표를 붙여요
//   시연 가짜 GPS가 움직이는 중(demoRoute)이면 서버가 '떠났다'고 답하기 전에도 바로 따라가요 (출발 직후부터)
const isMoving = computed(() => !!live.position.value && (!!demoRoute.value || (!currentStop.value && !!nextStop.value)) && !adding.value && !asking.value)
// 지도 따라가기: 내 위치가 있으면 머무는 중에도 늘 내 위치를 가운데에 둬요
//   시연 계정(개발자 모드)에서만 켜요 (중간발표 시연용). 일반 계정은 원래 지도 동작 그대로
//   검색 패널·AI 묻기 중에는 풀어요
const isFollowPaused = ref(false) // 지도를 손으로 끌면 따라가기를 멈춤 → [내 위치]를 누르면 다시 따라감
const isFollowing = computed(() => devMode.isOn && !isFollowPaused.value && !!live.position.value && !adding.value && !asking.value)
const heading = ref(null) // 진행 방향(도, 북=0)
const HEADING_MIN_MOVE = 0.00004 // 이만큼(약 4m)보다 적게 움직이면 방향을 안 바꿔요 (GPS 떨림에 화살표가 흔들리지 않게)
let lastPoint = null
watch(() => live.position.value, (point) => {
  if (!point) return
  if (lastPoint && Math.abs(point.lat - lastPoint.lat) + Math.abs(point.lng - lastPoint.lng) < HEADING_MIN_MOVE) return
  if (lastPoint) heading.value = toBearing(lastPoint, point)
  lastPoint = { lat: point.lat, lng: point.lng }
})
// 두 점 사이 방향(도). 북쪽이 0, 동쪽이 90
function toBearing(from, to) {
  const rad = Math.PI / 180
  const y = Math.sin((to.lng - from.lng) * rad) * Math.cos(to.lat * rad)
  const x = Math.cos(from.lat * rad) * Math.sin(to.lat * rad) - Math.sin(from.lat * rad) * Math.cos(to.lat * rad) * Math.cos((to.lng - from.lng) * rad)
  return (Math.atan2(y, x) / rad + 360) % 360
}
const doneCount = computed(() => stops.value.filter((stop) => stop.reach === 'done').length)
const isAllDone = computed(() => isReady.value && !currentStop.value && remainingStops.value.length === 0)
// 다음 날 번호: 여러 날 여행에서 오늘이 마지막 날이 아닐 때만 (아니면 null)
//   그날 마지막 장소(숙소)에 오면 [여행 마치기] 대신 [N일차 일정 보기]를 보여 줘요 (1일차 숙소에서 여행이 끝나 버리지 않게)
const nextDayNo = computed(() => {
  const trip = live.trip.value
  const today = todayText()
  if (!trip || !trip.endDate || today >= trip.endDate) return null
  return daysBetween(trip.startDate, today) + 2
})
const fixed = computed(() => (isReady.value ? status.value.fixed : null))
const lateMin = computed(() => (fixed.value && fixed.value.slackMin < 0 ? -fixed.value.slackMin : 0))
const isLate = computed(() => isReady.value && status.value.replan && lateMin.value > 0)

// 지연 알림을 접어 둘지
//   "그냥 갈게요"를 누른 뒤 그때보다 10분 넘게 더 늦지 않았으면 접어요
//   대안을 고른 뒤 여유가 5분 이하로 남은 것(늦기 전)도 접어요 (같은 카드가 [다음 장소로]를 다시 가리지 않게)
const isAlertMuted = computed(() => {
  if (!isReady.value || !fixed.value) return false
  return replan.isMutedFor(live.tripId.value, fixed.value.name, lateMin.value)
})
// [알림 끄기]로 이 예약의 늦음 배너를 껐는지 (놓침 카드는 그래도 뜸)
const isLateOff = computed(() => isReady.value && !!fixed.value && replan.isLateOffFor(live.tripId.value, fixed.value.name))
const alertLink = computed(() => (isReady.value && status.value.replan ? '/live/delay' : ''))
const currentAlert = computed(() => (isReady.value ? status.value.alert : null))
// 지연 알림 정리 (고정 칸 기준만)
//   1. 늦음 = 대안으로 만회할 수 있음 (late-·late-soon-)
//      → 위쪽 알림 띠 + [10분 뒤 다시] [알림 끄기]. 띠를 누르면 지연 화면(대안)
//   2. 놓침 = 어떤 방법으로도 못 맞춤 (lost-)
//      → 가운데 놓침 카드: 그대로 가기 / 빼고 다음으로 / 식당·카페면 비슷한 가게
//   3. 놓침 카드를 닫은 뒤(비슷한 가게 찾기 등)에는 알약으로만. 알약을 누르면 다시 떠요
const laterKey = ref('')
const pageRoute = useRoute()
const SNOOZE_MS = 10 * 60 * 1000 // [10분 뒤 다시]
let snoozeTimer = null
const similarStop = ref(null) // 비슷한 근처 가게를 찾는 중인 놓친 칸 (지도에 핀으로)
const similarNext = ref(null) // 그 칸 다음 고정 일정 { name, lat, lng } ("가는 길" 기준)
// 늦음 알림 제목. 시연 계정의 KTX 칸은 "몇 분 늦어요" 대신 열차를 놓치는지로 말해요 (missTrainTitle)
//   다른 계정은 서버 문구 그대로
function lateTitle(alert) {
  const fixedStatus = status.value && status.value.fixed
  if (devMode.isOn && fixedStatus && fixedStatus.slackMin < 0 && isBoardingPlace(fixedStatus.name)) return missTrainTitle(fixedStatus.name, fixedStatus.eta, fixedStatus.time)
  return alert.title
}
// 놓침 카드(가운데 "예약 놓침" 카드)를 여는 경우 두 가지
//   1. 서버 lost- 알림: 식당·카페 예약에 가장 빠른 방법으로도 못 닿음
//   2. 고른 예약 카드에서 [못 가게 됐어요]를 누름
const manualLostId = ref(null) // "못 가게 됐어요"로 연 칸 id
const isSkipping = ref(false)
const isLostAlert = computed(() => !!currentAlert.value && /^lost-/.test(currentAlert.value.key || ''))
const lostStop = computed(() => {
  const id = manualLostId.value || (isLostAlert.value ? Number(currentAlert.value.key.slice('lost-'.length)) : null)
  return id ? stops.value.find((stop) => stop.id === id) || null : null
})
const isLostOpen = computed(() => {
  if (!lostStop.value || pageRoute.path !== '/live' || adding.value) return false
  return manualLostId.value !== null || (!isAlertMuted.value && laterKey.value !== currentAlert.value.key)
})
const lostText = computed(() => (manualLostId.value ? '예약한 곳에 못 가게 됐나요?' : currentAlert.value.text))
// 놓침 카드 한 줄: "13:05 도착 · 35분 늦음" (도착 예상이 예약 시각보다 늦을 때만)
const lostArriveText = computed(() => {
  const stop = lostStop.value
  if (!stop || !stop.eta || !stop.time) return ''
  const late = toMinutes(stop.eta) - toMinutes(stop.time)
  return late > 0 ? stop.eta + ' 도착 · ' + toDuration(late) + ' 늦음' : ''
})
const isCardOpen = isLostOpen // 가운데 카드는 놓침 카드 하나뿐
// 고른 카드가 아직 안 간 식당·카페 예약이면 "못 가게 됐어요" 버튼
const LOST_BUTTON_SLACK_MIN = -1 // 시연 계정은 여유가 -1분 이하(늦을 때)일 때만 [못 가게 됐어요]를 보여요. 여유 41분이나 예약 앞 카페(여유 5분)에서 보이면 시연 대본에서 벗어나서
const selectedMealFixed = computed(() => {
  const stop = stops.value.find((item) => item.id === selected.value && item.fixed && item.meal && item.reach !== 'done' && item.reach !== 'here') || null
  if (!stop || !devMode.isOn) return stop // 일반 계정은 그대로
  const isTight = fixed.value && fixed.value.id === stop.id && fixed.value.slackMin <= LOST_BUTTON_SLACK_MIN
  return isTight ? stop : null
})

// 비슷한 근처 가게: 지도 위에 핀으로 (근처 찾기와 같은 자리, 지금 위치 기준)
function openSimilar() {
  const stop = lostStop.value
  if (!live.position.value) return showToast('아직 지금 위치를 받지 못했어요')
  closeLost()
  asking.value = false
  info.value = null
  // fixed도 넘겨요: 시연 계정에서 놓친 칸이 예약 자리면, SimilarSearch가 담기 전에 예약 시각부터 물어요
  similarStop.value = { id: stop.id, placeId: stop.placeId, name: stop.name, lat: stop.lat, lng: stop.lng, fixed: !!stop.fixed }
  similarNext.value = findNextFixed(stop)
  adding.value = true
}

// 놓친 칸 뒤의 첫 고정 일정 (비슷한 가게 "가는 길" 기준). 없으면 null → 현위치만
function findNextFixed(lost) {
  const index = stops.value.findIndex((stop) => stop.id === lost.id)
  for (const stop of stops.value.slice(index + 1)) {
    if (stop.fixed && stop.reach !== 'done' && stop.lat != null) return { name: stop.name, lat: stop.lat, lng: stop.lng }
  }
  return null
}

// 빼고 다음 장소로: 그 칸을 빼고 남은 일정을 당겨 다시 계산
async function skipLost() {
  const position = live.position.value
  if (!position) return showToast('아직 지금 위치를 받지 못했어요')
  if (isSkipping.value) return
  isSkipping.value = true
  try {
    const res = await skipStop(live.tripId.value, lostStop.value.id, position.lat, position.lng)
    closeLost()
    showToast(res.message)
    await live.refresh()
  } catch (e) {
    showToast(e.message)
  }
  isSkipping.value = false
}

// [그래도 갈게요]: 그대로 가기로 해요 → 이 예약의 지연 알림은 더 안 띄워요
//   [못 가게 됐어요]로 직접 연 카드면 닫기만 해요
function keepLost() {
  const stop = lostStop.value
  const isManual = manualLostId.value !== null
  closeLost()
  if (!isManual && stop) replan.muteFixed(live.tripId.value, stop.name, lateMin.value, true)
}

function closeLost() {
  if (isLostAlert.value) laterKey.value = currentAlert.value.key
  manualLostId.value = null
}

watch(isCardOpen, (isOpen) => (liveBanner.isCardOpen = isOpen), { immediate: true }) // 카드가 떠 있는 동안 시연 [+분] 버튼을 막음
onUnmounted(() => {
  liveBanner.isCardOpen = false
  clearTimeout(snoozeTimer)
})

// 새 알림이 오면(또는 화면에 들어오면) 펼칠지 정해요
//   같은 종류는 10분에 한 번만 펼치고, 나머지는 알약으로 접어 둬요
watch(() => (currentAlert.value ? currentAlert.value.key || currentAlert.value.title : null), () => {
  const alert = currentAlert.value
  if (!alert) return
  if (isAlertMuted.value && isAboutFixed(alert.key)) return // 그대로 가기로 한 예약은 더 안 알림
  if (isDemoHiddenAlert(alert)) return // 11/29 시연 계정: 이동 중 거짓 알림은 안 띄움 (아래 함수)
  if (isLateOff.value && isLateKey(alert.key) && isAboutFixed(alert.key)) return // [알림 끄기]를 누른 예약의 늦음 배너
  if (/^(late|lost)-/.test(alert.key || '')) {
    // 같은 예약의 옛 알림은 빼요 ("여유 N분뿐", "계획 시간 지남", 덜 늦었을 때의 늦음 알림)
    //   서로 다른 말을 하는 알림이 같이 보이지 않게
    removeLiveNotices((notice) => notice.key !== alert.key && isAboutFixed(notice.key))
  }
  if (/^lost-/.test(alert.key || '')) return // 놓침은 가운데 카드로
  if (!shouldOpenAlert(alert)) return
  rememberAlert(alert)
  queueAlert(alert)
}, { immediate: true })
// 11/29 시연 계정에서 안 띄울 알림인지 (위 알림 줄과 왼쪽 위 "⚠ 알림" 알약 둘 다 이 기준)
//   - 한강버스로 가는 예약의 늦음·빠듯 알림 (배 일정대로면 안 늦어요)
//   - 이미 떠나 이동 중인데 "○○에서 나갈 시간이에요"
//   - [다음 장소로]로 가는 중 늦음·빠듯 알림: 서버는 탄 걸 몰라 가는 길 점마다 새로 출발하는 걸로 재서 스시이세이 → 동서울 버스에서도 떴어요
//   (떠나기 전 늦음 카드·놓침 카드는 그대로)
function isDemoHiddenAlert(alert) {
  if (!alert) return false
  const key = alert.key || ''
  if (isBoatFixedAlert(key)) return true
  return isMovingDemo() && /^(?:overdue|tight|late-soon|late)-/.test(key)
}
// 시연 계정이 [다음 장소로]·한강버스로 이동하는 중인지 (DemoDrive가 이동하는 동안 길·탈것을 넣어 둬요)
function isMovingDemo() {
  return devMode.isOn && (!!demoRoute.value || !!demoRide.value)
}
// 11/29: 시연 계정이 떠나면 이미 떠 있던 "○○에서 나갈 시간이에요"도 알림 줄에서 지워요 (떠났는데 나갈 시간이라고 남아 있었어요)
watch(isMovingDemo, (isMoving) => {
  if (isMoving) removeLiveNotices((notice) => /^overdue-/.test(notice.key || ''))
})
// 시연 계정이 한강버스로 가는 예약에 대한 늦음·빠듯 알림인지 (DemoDrive가 배를 타는 동안 boatFixedId를 넣어 둬요)
function isBoatFixedAlert(key) {
  if (!devMode.isOn || !boatFixedId.value) return false
  const match = (key || '').match(/^(?:tight|missed|late-soon|late)-(\d+)/)
  return !!match && Number(match[1]) === boatFixedId.value
}
// 이 알림 key가 지금 고정 칸에 대한 지연 알림인지
//   key 모양: tight-·missed-·late-soon-·late-·lost- 뒤 번호 = 그 칸 id (예: late-12)
function isAboutFixed(key) {
  if (!fixed.value) return false
  const match = (key || '').match(/^(?:tight|missed|late-soon|late|lost)-(\d+)/)
  return !!match && Number(match[1]) === fixed.value.id
}
// 늦음 배너 알림인지 (빠듯 tight-, 늦음 late-·late-soon-). 놓침 lost-는 아님
function isLateKey(key) {
  return /^(?:tight|late)-/.test(key || '')
}
// 알약 누르기: 놓침이면 가운데 카드를 다시, 그 밖(늦음 포함)은 위 알림 줄에
function openAlert(alert) {
  if (/^lost-/.test(alert.key || '')) {
    laterKey.value = ''
    return
  }
  queueAlert(alert)
}
// 11/29: 다시 계산해서 그 예약이 이제 안 늦으면(여유 0분 이상) 옛 늦음·빠듯 알림을 알림 줄에서 지워요
//   (예: 시계가 바뀌거나, 카페를 넣거나 대안을 적용해 늦음이 풀렸는데 "3시간 16분 늦어요"가 남아 있었어요)
//   지금 서버가 내는 알림과 같은 key는 남겨요 (예: 여유 4분일 때의 빠듯 알림)
watch(() => (fixed.value ? fixed.value.id + ':' + fixed.value.slackMin + ':' + (currentAlert.value ? currentAlert.value.key : '') : ''), () => {
  const fixedNow = fixed.value
  if (!fixedNow || fixedNow.slackMin == null || fixedNow.slackMin < 0) return
  const alertKey = currentAlert.value ? currentAlert.value.key : ''
  removeLiveNotices((notice) => {
    const match = (notice.key || '').match(/^(?:tight|late-soon|late)-(\d+)/)
    return !!match && Number(match[1]) === fixedNow.id && notice.key !== alertKey
  })
})
// 지금 칸이 바뀌면(어느 칸에서 떠나면) 그 칸의 "○○에서 나갈 시간이에요"(leave-칸id-…) 알림을 닫아요 (지난 말이라서)
watch(() => (!isReady.value ? undefined : currentStop.value ? currentStop.value.id : null), (currentId) => {
  if (currentId === undefined) return // 아직 상황을 못 받았으면 그대로
  removeLiveNotices((notice) => {
    // 시연 계정은 서버 "나갈 시간"(overdue-칸id) 알림도 같이 지워요. 일반 계정은 leave-만
    //   (예: 팔각정을 나와 산청 가는 길에 팔각정 알림이 남아 있지 않게)
    const pattern = devMode.isOn ? /^(?:leave|overdue)-(\d+)/ : /^leave-(\d+)-/
    const match = (notice.key || '').match(pattern)
    return !!match && Number(match[1]) !== currentId
  })
})
// 서버 알림을 위쪽 알림 띠 줄에 넣어요 (닫을 때까지 남고, 앞 알림을 닫으면 이어서 보여요)
//   늦음 알림은 누르면 지연 화면(대안)으로 가고, [10분 뒤 다시] [알림 끄기] 버튼을 달아요
function queueAlert(alert) {
  const isLateAlert = /^late-/.test(alert.key || '')
  showLiveNotice({ key: alert.key || alert.title, title: isLateAlert ? lateTitle(alert) : alert.title, body: alert.text || '', warn: alert.level === 'danger', icon: 'i-warning',
    to: isLateAlert ? '/live/delay' : alertLink.value, at: status.value.now, isLate: isLateAlert })
}
// [10분 뒤 다시]: 배너를 닫고 10분 뒤에도 늦음이면 다시 띄움
function snoozeLate() {
  closeLiveNotice()
  clearTimeout(snoozeTimer)
  snoozeTimer = setTimeout(() => {
    const alert = currentAlert.value
    if (!alert || !/^late-/.test(alert.key || '') || isAlertMuted.value || isLateOff.value) return
    rememberAlert(alert)
    queueAlert(alert)
  }, SNOOZE_MS)
}
// [알림 끄기]: 이 예약의 늦음 배너는 더 안 띄움. 어떤 방법으로도 못 맞추게 되면 놓침 카드는 뜸
function turnOffLateAlert() {
  closeLiveNotice()
  clearTimeout(snoozeTimer)
  if (fixed.value) replan.turnOffLate(live.tripId.value, fixed.value.name)
}

// 첫 칸을 가운데에 고름 (지금 있는 곳 → 다음 곳)
watch(stops, (list) => {
  if (selected.value !== null && list.some((stop) => stop.id === selected.value)) return
  const first = currentStop.value || nextStop.value || list[0]
  selected.value = first ? first.id : null
})

// "2026-11-03T14:15:00" → "14:15"
function toClock(dateTime) {
  return dateTime ? dateTime.substring(11, 16) : null
}
function distText(meters) {
  if (meters == null) return ''
  return meters >= 1000 ? (meters / 1000).toFixed(1) + 'km' : meters + 'm'
}
function isWarnReach(reach) {
  return reach === 'tight' || reach === 'no' || reach === 'closed' || reach === 'missed'
}

// ------------------------------------------------------------ 지도 핀
const mapPins = computed(() => {
  const pins = []
  for (const stop of stops.value) {
    const isFit = !(adding.value && nearPlaces.value.length) && !askPlaces.value.length // 근처 찾기·AI 결과가 있으면 결과·내 위치만 보이게 맞춤
    // 다녀온 곳·지금 있는 곳은 점선 동선에서 빼요 (지금 위치 → 다음 장소는 nextPath 진짜 길로)
    const isRoute = stop.reach !== 'done' && stop.reach !== 'here'
    const no = shownNo(stop) // 넣을 순서를 고르는 중이면 넣은 뒤 번호
    pins.push({ key: stop.id, id: stop.id, tag: previewId.value === stop.id ? stop.name : '', lat: stop.lat, lng: stop.lng, text: no, icon: pinIcon(stop), cls: pinClass(stop), label: no + ' ' + stop.name, fit: isFit, route: isRoute })
  }
  // 시연 순환버스 정류장 (DemoDrive가 넣음, 일반 계정은 늘 빈 목록)
  for (const busStop of demoStops.value) {
    pins.push({ key: busStop.key, lat: busStop.lat, lng: busStop.lng, icon: 'i-busstop', tag: busStop.name, cls: ' pin--done', label: busStop.name, route: false })
  }
  if (slotPlace.value) {
    // 넣을 장소: 일정 핀처럼 번호로 (코랄). 순서를 옮기면 번호도 같이 바뀜
    const no = slotFirstNo.value + slotIndex.value
    pins.push({ key: 'slot-' + slotPlace.value.id, lat: slotPlace.value.lat, lng: slotPlace.value.lng, text: no, cls: ' pin--new pin--sel', label: no + ' ' + slotPlace.value.name + ' (새로)', route: false })
    return pins
  }
  for (const place of nearPlaces.value) {
    if (slotPlace.value && place.id !== slotPlace.value.id) continue // 자리 고르기 중에는 넣을 장소 핀만
    const cls = ' pin--res' + (place.id === nearPickedId.value ? ' pin--sel' : '')
    pins.push({ key: 'near-' + place.id, nearId: place.id, lat: place.lat, lng: place.lng, icon: nearIcon(place.category), cls, label: place.name + ', ' + distText(place.distance), route: false })
  }
  for (const place of askPlaces.value) {
    if (slotPlace.value && place.id !== slotPlace.value.id) continue
    const cls = ' pin--res' + (place.id === askPickedId.value ? ' pin--sel' : '')
    const tag = place.detourMinutes != null ? '+' + toDuration(place.detourMinutes) : '' // 가는 길에서 몇 분 더 (번호는 일정 번호와 헷갈려서 아이콘으로)
    pins.push({ key: 'ask-' + place.id, askId: place.id, lat: place.lat, lng: place.lng, icon: nearIcon(place.category), tag, cls, label: place.name + (tag ? ', 가는 길 ' + tag : ''), route: false })
  }
  return pins
})

// ------------------------------------------------------------ AI에게 묻기 결과 (지도에 그리기)
const askPlaces = computed(() => (asking.value && askFound.value ? askFound.value.places : []))
// 가는 길 띠: 서버가 준 GeoJSON(경도, 위도) → KakaoMap band 모양 [[[위도, 경도], ...]] (바깥 테두리만)
const askBand = computed(() => (askPlaces.value.length && askFound.value.band ? toBandRings(askFound.value.band) : []))
// 가는 길 위 가장 가까운 점 → 가게까지 잇는 점선
const askLinks = computed(() => {
  const links = []
  for (const place of askPlaces.value) {
    if (place.joinLat == null || place.joinLng == null) continue
    links.push({ from: [place.joinLat, place.joinLng], to: [place.lat, place.lng] })
  }
  return links
})
const askFitKey = computed(() => (askPlaces.value.length ? 'ask|' + askPlaces.value.map((place) => place.id).join(',') : ''))
const ASK_MAP_PADDING = { top: 100, right: 40, bottom: 440, left: 40 } // AI 채팅: 아래 채팅 패널(대화 + 카드 줄)만큼 비움

function toBandRings(geojson) {
  let shape = null
  try {
    shape = JSON.parse(geojson)
  } catch (e) {
    return []
  }
  const polygons = shape.type === 'MultiPolygon' ? shape.coordinates : shape.type === 'Polygon' ? [shape.coordinates] : []
  const rings = []
  for (const polygon of polygons) {
    if (!polygon[0]) continue
    rings.push(polygon[0].map((point) => [point[1], point[0]])) // [경도, 위도] → [위도, 경도]
  }
  return rings
}
// 핀을 고르면 그 장소 카드의 진짜 사진을 받아 둠. 길은 넣을 자리를 고를 때 전체 경로로 보여 줘요
const pickedPlace = computed(() => {
  if (askPickedId.value) return askPlaces.value.find((place) => place.id === askPickedId.value) || null
  if (nearPickedId.value) return nearPlaces.value.find((place) => place.id === nearPickedId.value) || null
  return null
})
watch(pickedPlace, (place) => {
  if (place) loadPhoto(place.id)
})

function onAskFound(found) {
  askFound.value = found
  askPickedId.value = null
}
// AI 채팅을 닫으면 지도에 그린 결과도 지움
watch(asking, (isOpen) => {
  if (isOpen) return
  askFound.value = null
  askPickedId.value = null
})

// 지금 위치 → 다음 장소 진짜 길 (KakaoMap paths 모양). 다음 장소나 길이 없으면 []
//   status.next.source가 estimate = 길찾기를 못 해서 직선으로 추정한 것 → 그리지 않아요
//     단, 시연 가짜 GPS가 움직이는 중이면 그 길(demoRoute)을 isGuess 점선으로 그려요
//   from(출발 쪽 걷는 점)은 상황을 받은 그때의 내 위치로 고정해요
//     GPS가 바뀔 때마다 길을 다시 그리지 않게 (상황은 30초마다 와요)
const statusFrom = ref(null)
watch(status, () => {
  const position = live.position.value
  statusFrom.value = position ? [position.lat, position.lng] : null
}, { immediate: true })
const nextPath = computed(() => {
  const next = isReady.value ? status.value.next : null
  if (!next || !statusFrom.value || !next.coords || next.coords.length < 2) return []
  const stop = stops.value.find((item) => item.id === next.id)
  if (!stop) return []
  if (next.source === 'estimate' && !demoRoute.value) return [] // 길찾기 실패면 직선을 그리지 않음 (진짜 길처럼 오해하지 않게)
  return [{
    coords: demoRoute.value || next.coords, // 시연 가짜 GPS가 움직이는 중이면 그 길 그대로 (점과 선이 같은 길)
    mode: stop.moveMode || 'walk',
    isGuess: next.source === 'estimate',
    from: statusFrom.value,
    to: [stop.lat, stop.lng],
  }]
})

function pinIcon(stop) {
  if (stop.reach === 'done') return 'i-check'
  if (stop.reach === 'here') return 'i-pin'
  if (stop.fixed) return 'i-lock'
  return ''
}
function pinClass(stop) {
  let cls = ''
  if (stop.reach === 'done') cls += ' pin--done'
  else if (stop.reach === 'here') cls += ' pin--here'
  else if (stop.fixed) cls += ' pin--fixed'
  if (stop.reach !== 'done' && stop.reach !== 'here' && (isWarnReach(stop.reach) || (isLate.value && !stop.fixed))) cls += ' pin--warn'
  if (selected.value === stop.id && stop.reach !== 'here') cls += ' pin--sel'
  return cls
}
function nearIcon(category) {
  const text = category || ''
  if (/카페|커피|디저트/.test(text)) return 'i-cup'
  if (/술|주점|바|호프|포차/.test(text)) return 'i-flag'
  return 'i-star'
}

function onPickPin(pin) {
  if (pin.askId) {
    askPickedId.value = pin.askId
    return
  }
  if (pin.nearId) {
    nearPickedId.value = pin.nearId
    return
  }
  const stop = stops.value.find((item) => item.id === pin.id)
  if (!stop) return
  cardFocus.value = { no: stop.id, at: Date.now() } // 아래 카드 줄도 이 장소 카드를 가운데로
  pickStop(stop, pin)
}

// ------------------------------------------------------------ 시트 위 큰 글자
const head = computed(() => {
  if (!isReady.value) return null
  if (demoRide.value) return { ...demoRide.value, cls: '' } // 시연 한강버스 타는 중: 숙소 칸이 아직 "지금 칸"이어도 이 줄 먼저 (일반 계정은 늘 null)
  const now = toMinutes(status.value.now)
  const current = currentStop.value
  if (current) {
    const arrived = current.arrivedAt ? toMinutes(toClock(current.arrivedAt)) : toMinutes(current.time)
    const isFromPlan = current.fixed || /숙소|호텔|숙박|모텔|게스트하우스/.test(current.category || '') // 예약·숙소는 일찍 와도 계획 시각부터 (서버 LiveStopFinder와 같음)
    const start = isFromPlan ? Math.max(arrived, toMinutes(current.time)) : arrived
    // 시연 계정의 서울역(KTX) 칸은 머무는 시간 대신 열차 시각을 떠날 시각으로 보여 줘요 (예: 19:30 → 19:00)
    const isTrain = devMode.isOn && current.fixed && isBoardingPlace(current.name)
    const leaveAt = isTrain ? toMinutes(current.time) : start + (current.stay || 0)
    const left = leaveAt - now
    if (left >= 0) {
      return { cap: current.name + ' 출발', big: toTime(leaveAt), strong: toDuration(left) + ' 남음', cls: '' }
    }
    const next = nextStop.value
    if (!next || !next.fixed) { // 다음이 예약이 아니면 더 있어도 경고하지 않음 (뒤 일정이 밀릴 뿐)
      // "+1시간 / 17분 계획보다 더"는 알아보기 어려워서 한 덩어리로 "1시간 17분 더 머무는 중"
      return { cap: current.name + '에서 계획보다', big: toDuration(-left), strong: '더 머무는 중', cls: '' }
    }
    const toNext = toMinutes(next.time) - now
    if (fixed.value && fixed.value.slackMin >= 0 && toNext > 0) { // 출발 시각은 지났어도 예약에 늦지 않으면 '지남' 대신 다음 예약까지 남은 시간
      return { cap: next.name + '까지', big: toDuration(toNext), strong: '남음', cls: '' }
    }
    return { cap: '출발 시간 지남', big: '+' + toDuration(-left), small: toTime(leaveAt) + ' 출발', cls: 'c-warning' }
  }
  const next = nextStop.value
  if (next) {
    const label = doneCount.value === 0 ? '첫 장소 ' : '다음 '
    const move = next.moveMin != null ? ' ' + (MODE_LABEL[next.moveMode] || '') + ' ' + toDuration(next.moveMin) : ''
    return { cap: label + next.name + '까지' + move, big: next.eta, strong: '도착 예정', cls: isWarnReach(next.reach) ? 'c-warning' : '' }
  }
  return { cap: '오늘 일정을 모두 다녀왔어요', big: status.value.now, strong: '지금', cls: '' }
})

const fixedBadge = computed(() => {
  if (!fixed.value) return null
  const slack = fixed.value.slackMin
  return { cls: slack < 0 ? 'badge--warning' : 'badge--success', text: fixed.value.name + (slack < 0 ? ' ' + toDuration(-slack) + ' 늦음' : ' 여유 ' + toDuration(slack)) }
})

// ------------------------------------------------------------ 장소 사진
// 여행 상세·장소 상세와 같은 사진을 써요 (POST /places/photos/trip: 칸 이름 → 사진 주소)
// 여행마다 한 번만 받아 두고 다시 써요
const photos = ref({})
let photosTripId = null
let photosNames = '' // 11/29 시연 계정: 사진을 받은 칸 이름들 (여행 중에 새로 넣은 공간갑·스시이세이도 사진이 나오게)
watch(() => live.trip.value, async (trip) => {
  if (!trip || !trip.stops) return
  const names = trip.stops.map((stop) => stop.name).join('|')
  const isNewStops = devMode.isOn && names !== photosNames // 시연 계정만: 같은 여행이어도 칸이 바뀌면 다시 받음
  if (trip.id === photosTripId && !isNewStops) return
  photosTripId = trip.id
  photosNames = names
  prepareShare(trip.id) // 11/29 시연 계정: 카톡 공유를 미리 준비 (누르면 바로 열리게)
  photos.value = await getTripPhotos(trip.stops).catch(() => ({}))
}, { immediate: true })
// 그 장소 사진, 없으면 분류 기본 그림
const DEMO_STATION_PHOTO = '/img/demo/seoul-station.webp' // 시연 계정 서울역 카드 사진 (분류 기본 그림(국밥) 대신)
function photoOf(stop) {
  if (devMode.isOn && stop.name === '서울역' && !photos.value[stop.name]) return DEMO_STATION_PHOTO
  return photos.value[stop.name] || imageFor(stop.category)
}

// ------------------------------------------------------------ 카드
const cards = computed(() => stops.value.map((stop) => {
  // seq(번호)는 사진 위 배지, name은 이름 줄에 써요 (고정 칸은 번호 없이 자물쇠)
  // title은 '번호 이름' 한 덩어리 (화면 읽기용)
  const card = { no: stop.id, stopId: stop.id, img: photoOf(stop), title: stop.fixed ? stop.name : stop.no + ' ' + stop.name, seq: stop.fixed ? null : stop.no, name: stop.name, fixed: stop.fixed, leg: null, legState: '', state: '', sub: '', subCls: '' }
  if (stop.moveMin != null) {
    card.leg = { mode: LEG_MODE[stop.moveMode] || 'walk', min: stop.moveMin, dist: distText(stop.moveMeters) }
    card.legState = stop.id === (nextStop.value && nextStop.value.id) ? 'now' : ''
  }
  if (stop.reach === 'done') {
    card.state = 'done'
    card.sub = (toClock(stop.arrivedAt) || stop.time) + ' 다녀옴'
  } else if (stop.reach === 'here') {
    card.state = 'now'
    card.sub = '지금 여기' + (stop.arrivedAt ? ' · ' + toClock(stop.arrivedAt) + ' 도착' : '')
    card.subCls = 'c-coral'
  } else if (stop.reach === 'closed') {
    card.sub = stop.closedReason || '도착할 때 문을 닫아요'
    card.subCls = 'c-danger'
  } else if (stop.fixed) {
    fillFixedSub(card, stop)
  } else {
    fillPlainSub(card, stop)
  }
  return card
}))

// 카드 상태 줄은 "언제 도착하냐"를 보여 줘요
//   일반 칸: 늦어도 뒤로 밀릴 뿐이라(서버도 출발 알림을 안 냄) 도착 시각 + 줄 그은 원래 시각만
//   고정 칸: 늦을 때만 색으로 경고해요 (모든 카드가 주황이면 진짜 중요한 경고가 묻혀서)
const LATE_NOTE_MIN = 5 // 계획보다 5분 이상 늦을 때만 줄 그은 원래 시각을 붙여요

// 계획 시각보다 예상 도착이 몇 분 늦은지 (모르면 0)
function lateMinutes(stop) {
  if (!stop.eta || !stop.time) return 0
  return toMinutes(stop.eta) - toMinutes(stop.time)
}

// 예약(고정) 칸: "예약 12:30 · 12:41 도착", 늦으면 "예약 12:30 · 11분 늦어요"(주황), 이미 지났으면 빨강
function fillFixedSub(card, stop) {
  const late = lateMinutes(stop)
  if (stop.reach === 'missed') {
    card.sub = '예약 ' + stop.time + ' · 시간이 지났어요'
    card.subCls = 'c-danger'
  } else if (late > 0) {
    card.sub = '예약 ' + stop.time + ' · ' + toDuration(late) + ' 늦어요'
    card.subCls = 'c-warning'
  } else {
    card.sub = '예약 ' + stop.time + (stop.eta ? ' · ' + stop.eta + ' 도착' : '')
  }
}

// 일반 칸: "11:48 도착", 늦으면 원래 시각에 줄을 그어 앞에 "~~10:00~~ 11:48 도착" (was). 다음 예약에 못 닿는 칸(tight·no)만 주황
function fillPlainSub(card, stop) {
  card.sub = stop.eta ? stop.eta + ' 도착' : stop.time + ' 계획'
  const late = lateMinutes(stop)
  if (late >= LATE_NOTE_MIN) card.was = stop.time // 원래 계획 시각에 줄을 그어 앞에 (기차·비행기 앱의 시각 변경 표시처럼)
  if (isWarnReach(stop.reach)) card.subCls = 'c-warning'
}

// 카드·핀을 눌렀을 때
//   다녀온 곳 → 정보창 / 지금 있는 곳 → 내 위치로 / 남은 곳 → 고르기
//   고른 남은 곳(고정 칸 빼고)을 한 번 더 누르면 미리 바꾸기 화면(/live/pin)
function pickStop(stop, point) {
  if (stop.reach === 'done') return toggleInfo(stop, point)
  info.value = null
  if (stop.reach === 'here') return locate()
  if (selected.value === stop.id && !stop.fixed) return router.push('/live/pin?id=' + live.tripId.value + '&stopId=' + stop.id)
  selected.value = stop.id
  previewStop(stop)
}

// 카드를 옆으로 넘겼을 때도 그 곳을 잠깐 보여 줘요 (같은 카드면 다시 안 움직임)
function onCardScrolled(id) {
  if (selected.value === id) return
  selected.value = id
  const stop = stops.value.find((item) => item.id === id)
  clearTimeout(scrollTimer)
  if (stop && stop.reach !== 'done' && stop.reach !== 'here') scrollTimer = setTimeout(() => previewStop(stop), PREVIEW_SCROLL_WAIT_MS)
}

// 그 곳으로 부드럽게 가서 이름표와 함께 보여 줘요
//   저절로 내 위치로 돌아오지 않아요 (보다가 튀면 불편해서). 돌아오기는 [내 위치] 버튼
function previewStop(stop) {
  if (!mapRef.value || stop.lat == null || adding.value) return
  previewId.value = stop.id
  mapRef.value.flyTo(stop.lat, stop.lng, Math.min(mapRef.value.getLevel(), PREVIEW_LEVEL))
}
// 지도를 만지면 이름표를 지움
function onMapTouched() {
  previewId.value = null
  if (devMode.isOn) isFollowPaused.value = true // 시연 계정: 손으로 지도를 옮기면 따라가기 멈춤
}
onUnmounted(() => {
  clearTimeout(scrollTimer)
})
function pickCard(card) {
  const stop = stops.value.find((item) => item.id === card.stopId)
  if (stop) pickStop(stop, null)
}

function toggleInfo(stop, point) {
  if (info.value && info.value.id === stop.id) {
    info.value = null
    return
  }
  const xy = point && point.x != null ? point : mapRef.value && mapRef.value.pointOf(stop.lat, stop.lng)
  if (!xy) return
  const arrived = toClock(stop.arrivedAt)
  const departed = toClock(stop.departedAt)
  const time = arrived ? arrived + (departed ? '–' + departed : '') + ' 다녀옴' : stop.time + ' 계획 · 도착 기록 없음'
  info.value = { id: stop.id, name: stop.name, time, x: xy.x, y: xy.y }
}

// 이동 칩 시트: 앞 칸(첫 남은 칸이면 지금 위치) → 이 칸
const segFrom = computed(() => {
  if (!segCard.value) return null
  const index = stops.value.findIndex((stop) => stop.id === segCard.value.stopId)
  const before = stops.value[index - 1]
  const isFromMe = !before || before.reach === 'done'
  if (isFromMe && live.position.value) return { name: '지금 위치', img: '/img/mapB.svg', lat: live.position.value.lat, lng: live.position.value.lng }
  return { name: before.name, img: photoOf(before), lat: before.lat, lng: before.lng }
})
// 이동 칩 시트에서 수단 바꾸기: 그 칸의 저장된 수단(null = 자동). 칸 원본은 여행 전체(live.trip)에서 찾아요
const isSavingMode = ref(false)
const segTripStop = computed(() => {
  if (!segCard.value || !live.trip.value) return null
  return (live.trip.value.stops || []).find((stop) => stop.id === segCard.value.stopId) || null
})
const segMode = computed(() => (segTripStop.value ? segTripStop.value.mode || null : null))
const MODE_DONE_TEXT = { walk: '도보로', transit: '대중교통으로', taxi: '택시로' }

// 고른 수단을 저장하고(② PUT /trips/{id}/stops/{stopId}) 도착 예상을 다시 계산해요
//   이 API는 memo를 안 보내면 메모를 지워서, 원래 메모를 같이 보내요 (API.md)
//   다른 값(day·time 등)은 안 보내면 그대로예요
async function changeSegMode(mode) {
  const stop = segTripStop.value
  if (!stop || isSavingMode.value) return
  isSavingMode.value = true
  try {
    await updateStop(live.tripId.value, stop.id, { mode: mode, memo: stop.memo ?? null })
    await live.refresh()
    // 시트는 처음 누른 카드(이동 분·거리)를 들고 있어서, 다시 계산한 카드로 바로 바꿔 줘요 (닫지 않아도 새 시간이 보이게)
    segCard.value = cards.value.find((card) => card.stopId === stop.id) || segCard.value
    showToast(mode ? MODE_DONE_TEXT[mode] + ' 바꿨어요 · 도착 시간을 다시 계산했어요' : '거리에 맞춰 자동으로 골라요')
  } catch (e) {
    showToast(e.message)
  } finally {
    isSavingMode.value = false
  }
}

const segTo = computed(() => {
  if (!segCard.value) return null
  const stop = stops.value.find((item) => item.id === segCard.value.stopId)
  return { name: stop.name, img: photoOf(stop), lat: stop.lat, lng: stop.lng }
})

// ------------------------------------------------------------ 오른쪽 버튼·칩
function locate() {
  isFollowPaused.value = false // 다시 내 위치 따라가기
  if (mapRef.value && mapRef.value.focusMe()) return
  showToast('아직 지금 위치를 받지 못했어요')
}

// 같이 간 사람에게 일정 보내기
//   공유 링크(/s/코드, 로그인 없이 열림)를 카카오톡 피드로 보내요. 카카오를 못 쓰면 링크 복사
//   바뀐 일정 화면도 같은 공유를 써서 utils/tripShare.js에 있어요
async function share() {
  const next = remainingStops.value.slice(0, 2).map((stop) => stop.eta + ' ' + stop.name)
  try {
    const title = live.trip.value ? live.trip.value.title : '여행 일정'
    const result = await shareTrip(live.tripId.value, title, next.join(' · ') || '착착트립 일정', '일정 보기')
    if (result === 'copied') showToast('일정 링크를 복사했어요 · 메신저에 붙여 넣어 보내세요')
  } catch (e) {
    showToast('공유하지 못했어요 · ' + e.message)
  }
}

// + 버튼 메뉴: 하나 누르면 메뉴를 닫고 실행
function runFab(action) {
  fabOpen.value = false
  action()
}
function openToday() {
  router.push('/trips/today?id=' + live.tripId.value + '&back=' + encodeURIComponent('/live'))
}
function openLink() {
  linkOpen.value = true
}
async function onLinkAdded(message) {
  linkOpen.value = false
  showToast(message)
  await live.refresh()
}

// 장면 2 "시간이 남아요" 가운데 카드 (시연 계정만)
//   버스에서 내린 뒤 예약까지 시간이 남으면 "근처 카페에서 쉬었다 갈까요?"를 물어요
//   [근처 카페 보기] → AI 채팅을 열고 예약 가게 근처 카페를 바로 찾아요 ([어디 갈까?]로 물으면 지금 자리 근처 펍을 추천해서)
//   가게 좌표가 없으면 질문만 채워서 열어요
const askDraft = ref('')
const askCafeNear = ref(null) // 열면 바로 이 예약 가게 근처 카페를 찾음 (AskPanel cafeNear)
function findRestCafe() {
  const name = restAsk.value ? restAsk.value.name : ''
  const stop = (live.trip.value.stops || []).find((item) => item.name === name && item.lat != null)
  restAsk.value = null
  askCafeNear.value = stop ? { name: stop.name, lat: stop.lat, lng: stop.lng } : null
  askDraft.value = stop ? '' : name + ' 근처 카페'
  openAsk()
}
function keepGoing() {
  restAsk.value = null
}
function openAsk() {
  asking.value = true
  adding.value = false
  info.value = null
}
// [근처 찾기] 버튼은 없어요 ([어디 갈까?] AI 채팅과 같은 일이라서)
// 아래 near… 값은 비슷한 가게 찾기(놓침 카드에서 엶)가 써요
function closeNear() {
  adding.value = false
  similarStop.value = null
  similarNext.value = null
  nearPlaces.value = []
  nearRadius.value = null
  nearCenter.value = null
  nearPickedId.value = null
}
function onNearResults(result) {
  nearPlaces.value = result.places
  nearRadius.value = result.radius
  nearCenter.value = result.center || null // 비슷한 가게 "가는 길"이면 원 중심이 지금 위치가 아님
}
const nearRing = computed(() => {
  const center = nearCenter.value || live.position.value
  return adding.value && nearRadius.value && center ? { lat: center.lat, lng: center.lng, radius: nearRadius.value } : null
})
const nearFitKey = computed(() => (nearPlaces.value.length ? nearPlaces.value.map((place) => place.id).join(',') + '|' + nearRadius.value : ''))
const NEAR_MAP_PADDING = { top: 100, right: 40, bottom: 230, left: 40 } // 근처 찾기: 아래 검색 카드만큼 비움
const PREVIEW_LEVEL = 3 // 카드를 눌러 볼 때 확대 단계 (겹친 핀이 벌어져 보이는 정도)
const PREVIEW_SCROLL_WAIT_MS = 250 // 카드를 넘기다 0.25초 멈춘 뒤에 지도를 움직여요
let scrollTimer = null
const LIVE_MAP_PADDING = { top: 150, right: 70, bottom: 444, left: 40 }
const mapPadding = computed(() => {
  if (adding.value && nearPlaces.value.length) return NEAR_MAP_PADDING
  if (askPlaces.value.length) return ASK_MAP_PADDING
  return LIVE_MAP_PADDING
})

// 근처 찾기·AI 채팅에서 일정에 넣으면 지금 상황을 다시 받아요
async function onAdded(message) {
  closeNear()
  asking.value = false
  showToast(message)
  await live.refresh()
}
// 일정에 넣기 → 넣을 자리 고르기. 시트가 고른 자리로 계산한 전체 경로를 지도에 그리고 화면을 맞춤
const slotPlace = ref(null) // 넣을 장소 (시트가 열려 있으면)
const slotPath = ref([]) // 고른 자리로 계산한 전체 경로선
const slotIndex = ref(0) // 새 장소 자리 (0이면 남은 첫 칸 앞)
const NO_PATHS = [] // 순서를 고르는 동안은 길을 안 그림. 매번 새 []를 넘기면 지도가 끝없이 다시 그려져서 한 번만 만들어 둠
const slotFirstNo = computed(() => (remainingStops.value.length ? remainingStops.value[0].no : stops.value.length + 1)) // 남은 첫 칸 번호
// 지도 핀 번호: 넣을 순서를 고르는 중이면 새 장소 자리부터 뒤 칸은 하나씩 밀림
function shownNo(stop) {
  if (!slotPlace.value) return stop.no
  const index = remainingStops.value.findIndex((item) => item.id === stop.id)
  return index >= 0 && index >= slotIndex.value ? stop.no + 1 : stop.no
}
const SLOT_MAP_PADDING = { top: 110, right: 56, bottom: 440, left: 56 } // 아래 자리 고르기 시트만큼 비움
function openSlotSheet(place) {
  askCafeNear.value = null // 자리 고르기에서 뒤로 와도 카페를 다시 찾지 않고, 찾았던 목록을 그대로 보여요
  slotPlace.value = place
  slotPath.value = []
  slotIndex.value = 0
}
function closeSlotSheet() {
  slotPlace.value = null
  slotPath.value = []
}
function onSlotRoute(coords) {
  slotPath.value = coords
  if (coords.length > 1 && mapRef.value) mapRef.value.fitPoints(coords, SLOT_MAP_PADDING)
}
async function onSlotAdded(message) {
  closeSlotSheet()
  await onAdded(message)
}

async function onAskAdd(place) {
  await onAdded(place.message || place.name + '을(를) 다음 일정으로 넣었어요')
}

async function finish() {
  if (isFinishing.value) return
  isFinishing.value = true
  try {
    await finishTrip(live.tripId.value)
    clearChat(chatKey(live.trip.value)) // 끝난 여행의 AI 대화는 이 브라우저에서 지움
    router.replace('/retro?id=' + live.tripId.value)
  } catch (e) {
    showToast(e.message)
    isFinishing.value = false
  }
}

// ------------------------------------------------------------ 여행 끝
// 마지막 날의 마지막 칸에 도착하면: 끝 시트(총 지출) → "회고 보기"로 여행 끝내기
//   고정 칸이 아니어도 띄워요 (마지막이 카페처럼 느슨한 칸이어도 여행이 끝나게)
//   닫았거나 일찍 끝낼 때는 카드 줄 끝의 [여행 끝내기] 카드로
const endStop = ref(null) // 끝 시트를 띄운 칸 { name, eta }
let isEndShown = false // 닫아도 다시 안 띄움
const isAskingEnd = ref(false) // [여행 끝내기] 카드를 눌러 한 번 더 묻는 중

// 끝 카드(카드 줄 맨 끝 트리피)를 누름
//   여러 날 여행의 마지막 날이 아니면 마무리 창 없이 "내일로 이어져요"만 알려 줘요
//   날짜가 바뀌면 30초 안에 서버 상황이 2일차 칸으로 바뀌어서, 따로 넘길 필요가 없어요
function onEndCard() {
  if (nextDayNo.value) return showToast('오늘 일정은 여기까지예요 · 내일 아침 ' + nextDayNo.value + '일차 일정으로 이어져요')
  isAskingEnd.value = true
}

// [여행 끝내기] 확인: 여행을 끝내고 회고로
function confirmEnd() {
  isAskingEnd.value = false
  finish()
}

watch(status, () => {
  if (isEndShown || !status.value || !live.trip.value) return
  const last = status.value.stops[status.value.stops.length - 1]
  if (!last || (last.reach !== 'here' && last.reach !== 'done')) return
  if (!isLastDayStop(last.id)) return
  isEndShown = true
  endStop.value = { name: last.name, eta: status.value.now, time: last.time }
})

// 이 칸이 여행 마지막 날의 칸인지
function isLastDayStop(stopId) {
  const stops = live.trip.value.stops
  let lastDay = 0
  for (const stop of stops) lastDay = Math.max(lastDay, stop.day || 0)
  const stop = stops.find((item) => item.id === stopId)
  return !!stop && stop.day === lastDay
}

function showDemo() {
  setFakeGps(true)
  restartMoving()
}

// 개발자 모드에서 가짜 GPS를 켜고 끄면 처음부터 다시 받아요
function restartMoving() {
  live.stop()
  isDemo.value = isFakeGps() && !devMode.isFlow
  live.start(isDemo.value, isNoRealGps())
}

// ------------------------------------------------------------ 처음 여행 안내
// 이 브라우저에서 처음 여행 중 화면에 들어올 때 한 번만 보여요
//   지도·카드가 다 그려지게 0.8초 뒤에 시작해요
//   주소에 ?tour=1을 붙이면 다시 보여요 (시연·촬영용)
const TOUR_DELAY_MS = 800
const isTourOn = ref(false)

watch(isReady, (ready) => {
  const isForced = pageRoute.query.tour === '1'
  if (!ready || isTourOn.value || (!isForced && isTourDone())) return
  setTimeout(() => {
    fabOpen.value = false
    isTourOn.value = true
  }, TOUR_DELAY_MS)
}, { immediate: true })

function finishTour() {
  isTourOn.value = false
  markTourDone()
}
</script>

<template>
  <div class="scr scr-Live">
    <div class="app">
      <DevDot @clock="live.refresh()" @gps="restartMoving" />
      <DemoDrive :live="live" /><!-- 시연 계정만: 작은 "다음 장소로" 버튼 (GPS 이동 + 시계 배속만 자동) -->
      <!-- 첫 안내(코치 마크): 처음 한 번만 트리피가 버튼을 하나씩 짚어 줘요. 패널·가운데 카드가 떠 있으면 미뤄요 -->
      <LiveTour v-if="isTourOn && isReady && !adding && !asking && !isLostOpen && !isAskingEnd && !endStop" @finish="finishTour" />
      <TripEndSheet v-if="endStop && live.trip.value" :trip="live.trip.value" :place-name="endStop.name" :arrived-at="endStop.eta" :planned-at="endStop.time" :is-busy="isFinishing" @finish="finish" @close="endStop = null" />
      <!-- 여행 끝내기 확인 창: 여행을 마친 트리피가 맞아 줘요 (위 그림 → 글 → 버튼) -->
      <template v-if="isAskingEnd">
        <div class="dim" style="z-index: 8" @click="isAskingEnd = false"></div>
        <section class="modal end-modal" role="alertdialog" aria-modal="true" aria-labelledby="end-modal-title" style="z-index: 9">
          <div class="end-modal__art" aria-hidden="true">
            <span class="end-modal__glow"></span>
            <img src="/img/trippie-flag.webp" alt="" class="end-modal__img" />
          </div>
          <div class="end-modal__text">
            <span class="end-modal__eyebrow">여행 수고했어요!</span>
            <h2 id="end-modal-title" class="h-title">여기서 여행을 마무리할까요?</h2>
            <p class="end-modal__desc">다녀온 길과 남긴 기록을<br />회고에서 돌아볼 수 있어요</p>
          </div>
          <div class="modal__btns">
            <button type="button" class="btn btn--secondary btn--lg" @click="isAskingEnd = false">계속 여행</button>
            <button type="button" class="btn btn--primary btn--lg" :disabled="isFinishing" @click="confirmEnd"><i class="ic i-flag" aria-hidden="true"></i>마무리하기</button>
          </div>
        </section>
      </template>
      <!-- 안내 문구 화면: 진행 중인 여행이 없거나 위치를 기다릴 때 -->
      <template v-if="!isReady">
        <header class="topbar">
          <button type="button" class="iconbtn" aria-label="뒤로가기" @click="goBack('/')"><i class="ic ic--l i-back" aria-hidden="true"></i></button>
          <h1 class="topbar__title">여행 중</h1>
          <span style="width: 44px"></span>
        </header>
        <div class="live-msg">
        <PageMessage v-if="live.phase.value === 'loading'" is-loading title="진행 중인 여행을 찾는 중이에요" />
        <PageMessage v-else-if="live.phase.value === 'none'" icon="i-route" title="진행 중인 여행이 없어요" text="여행 상세에서 '여행 시작'을 누르면 지금 위치로 남은 일정을 계산해 드려요" to="/trips" button="내 여행 보기" />
        <section v-else-if="live.phase.value === 'gps-error'" class="page-msg">
          <span class="ico-tile ico-tile--warn" style="width: 56px; height: 56px"><i class="ic ic--xl i-locate" aria-hidden="true"></i></span>
          <h2 class="h-title">지금 위치를 받을 수 없어요</h2>
          <p class="t-cap">{{ live.gpsError.value }}</p>
          <button type="button" class="btn btn--primary btn--lg" @click="live.retryGps()">다시 시도</button>
          <button v-if="devMode.isOn" type="button" class="btn btn--secondary btn--lg" @click="showDemo">시연용 이동으로 보기</button>
        </section>
        <PageMessage v-else is-loading title="지금 위치를 찾는 중이에요" text="위치를 받으면 남은 일정과 도착 예상 시간을 계산해요" />
        </div>
      </template>

      <template v-else>
        <KakaoMap
          v-if="!isMapFailed"
          ref="mapRef"
          :pins="mapPins"
          :me="live.position.value"
          :follow="isFollowing"
          :smooth="devMode.isOn"
          :heading="devMode.isOn && isMoving ? heading : null"
           :paths="slotPlace ? NO_PATHS : nextPath"
          :show-route="false"
          :ring="nearRing"
          :band="askBand"
          :links="askLinks"
          :preview="slotPath"
          :fit-key="adding ? nearFitKey : askFitKey"
          :padding="mapPadding"
          @pick="onPickPin"
          @touch="onMapTouched"
          @me-point="mePoint = $event"
          @fail="isMapFailed = true"
        />
        <p v-else class="t-cap" style="position: absolute; top: 200px; left: 24px; right: 80px; text-align: center">지도를 불러오지 못했어요</p>

        <!-- 다녀온 곳 정보창 -->
        <div v-if="info" class="payinfo" :style="{ left: Math.max(12, info.x - 30) + 'px', top: info.y - 24 + 'px', transform: 'translateY(-100%)' }" role="dialog" aria-label="다녀온 곳 정보">
          <b>{{ info.name }}</b>
          <span class="t-cap tn">{{ info.time }}</span>
        </div>

        <header class="topbar topbar--float">
          <button type="button" class="iconbtn iconbtn--float" aria-label="뒤로가기" @click="goBack('/')"><i class="ic ic--l i-back" aria-hidden="true"></i></button>
          <span style="flex: 1"></span>
          <NotiBell float />
        </header>

        <!-- 가운데 놓침 카드 (떠 있으면 위쪽 알림 띠는 숨겨요) -->
        <LostFixedCard v-if="isLostOpen" :name="lostStop.name" :text="lostText" :arrive-text="lostArriveText" :place-id="lostStop.placeId" :can-find-similar="!!lostStop.placeId && !!lostStop.meal" :is-skipping="isSkipping" @similar="openSimilar" @skip="skipLost" @keep="keepLost" />
        <!-- 장면 2 "시간이 남아요" 가운데 카드 (시연 계정만). 고르기 전엔 시계와 [다음 장소로]가 멈춰요 -->
        <div v-if="restAsk && !isLostOpen" class="rest-pop" role="alertdialog" aria-modal="true" aria-label="시간이 남아요">
          <section class="rest-pop__card">
            <b class="rest-pop__title">{{ restAsk.name }}까지 <span class="rest-pop__good">{{ toDuration(restAsk.slackMin) }}</span> 남아요</b>
            <span class="rest-pop__text">예약 시각까지 시간이 남아요. 근처 카페에서 쉬었다 갈까요?</span>
            <button type="button" class="btn btn--primary btn--lg btn--block" @click="findRestCafe">근처 카페 보기</button><!-- 예약 가게 근처 카페를 골라 넣기 -->
            <button type="button" class="btn btn--secondary btn--lg btn--block" @click="keepGoing">이대로 갈게요</button>
          </section>
        </div>
        <!-- 출발 전 한강버스 가운데 팝업 (시트 안에 두면 버튼에 가려서). 권할 배가 없으면(서버 204) 안 떠요 -->
        <HangangBusOption v-if="boatFor && !isLostOpen" :key="boatFor.id" before-leave popup :from-lat="boatFrom.lat" :from-lng="boatFrom.lng" :to-lat="boatFor.lat" :to-lng="boatFor.lng" :arrive-by="boatFor.time" @skip="skippedBoatIds.push(boatFor.id)" />
        <!-- 위쪽 알림 띠: 한 장씩 보이고, 위로 밀어 닫아야 다음 알림이 나와요 (저절로 안 사라져요) -->
        <AppNoti
          v-if="!isCardOpen && !isAskingEnd && liveBanner.queue.length && !adding"
          :key="liveBanner.queue[0].title + liveBanner.queue[0].body"
          :title="liveBanner.queue[0].title"
          :body="liveBanner.queue[0].body + (liveBanner.queue.length > 1 ? ' · 알림 ' + (liveBanner.queue.length - 1) + '개 더' : '')"
          :icon="liveBanner.queue[0].icon || 'i-route'"
          :warn="liveBanner.queue[0].warn"
          :to="liveBanner.queue[0].to || ''"
          @close="closeLiveNotice"
          @open="closeLiveNotice"
        >
          <template v-if="liveBanner.queue[0].isLate">
            <button type="button" class="btn btn--secondary btn--sm" @click.stop="snoozeLate">10분 뒤 다시</button>
            <button type="button" class="btn btn--primary btn--sm" @click.stop="turnOffLateAlert">알림 끄기</button>
          </template>
        </AppNoti>
        <!-- 알림 띠 오른쪽 위: 알림이 생긴 시각 + 작은 X (PC 마우스로도 한 번에 닫게, 위로 밀기도 돼요) -->
        <span v-if="!isCardOpen && !isAskingEnd && liveBanner.queue.length && !adding" class="live-noti-at">{{ liveBanner.queue[0].at || '' }}</span>
        <button v-if="!isCardOpen && !isAskingEnd && liveBanner.queue.length && !adding" type="button" class="live-noti-x" aria-label="알림 닫기" @click="closeLiveNotice"><i class="ic ic--s i-close" aria-hidden="true"></i></button>
        <!-- 알약: 알림 띠를 다 닫으면 왼쪽 위 작은 둥근 버튼으로 남아요. 누르면 지금 알림을 다시 띄워요 -->
        <template v-else-if="status.alert && !isAlertMuted && !(isLateOff && isLateKey(status.alert.key)) && !isDemoHiddenAlert(status.alert) && !adding">
          <button type="button" class="pill-alert live-pill" :aria-label="isLate ? '지연 알림 펼치기' : '알림 펼치기'" @click="openAlert(status.alert)">
            <i class="ic ic--s i-warning" aria-hidden="true"></i><span class="tn">{{ isLate ? '+' + toDuration(lateMin) : '알림' }}</span><i class="ic ic--s i-down" aria-hidden="true"></i>
          </button>
        </template>

        <!-- 오른쪽 떠 있는 버튼: [내 위치] + [+] 메뉴(링크 추가·내 일정·일정 공유) -->
        <div v-if="fabOpen" class="live-fab-dim" @click="fabOpen = false"></div>
        <div v-if="!adding && !asking" class="live-fab" data-sheet-follow>
          <div v-if="fabOpen" class="live-fab__list" role="menu" aria-label="더 보기">
            <button type="button" role="menuitem" class="live-fab__item" @click="runFab(openLink)"><span class="live-fab__text">링크 추가</span><span class="live-fab__ic live-fab__ic--link"><i class="ic i-link" aria-hidden="true"></i></span></button>
            <button type="button" role="menuitem" class="live-fab__item" @click="runFab(openToday)"><span class="live-fab__text">내 일정 {{ doneCount }}/{{ stops.length }}</span><span class="live-fab__ic live-fab__ic--plan"><i class="ic i-calendar" aria-hidden="true"></i></span></button>
            <button type="button" role="menuitem" class="live-fab__item" @click="runFab(share)"><span class="live-fab__text">일정 공유</span><span class="live-fab__ic live-fab__ic--share"><i class="ic i-share" aria-hidden="true"></i></span></button>
          </div>
          <!-- [내 위치]: [+] 위에 떠 있다가, 메뉴를 열면 내려가며 사라져요 (메뉴가 [+] 바로 위에 뜨게) -->
          <button type="button" class="live-fab__me" :class="{ 'is-hidden': fabOpen }" aria-label="내 위치로" :aria-hidden="fabOpen" :tabindex="fabOpen ? -1 : 0" @click="locate"><i class="ic i-locate" aria-hidden="true"></i></button>
          <button type="button" class="live-fab__main" data-tour="fab" :class="{ 'is-open': fabOpen }" :aria-label="fabOpen ? '메뉴 닫기' : '메뉴 열기'" :aria-expanded="fabOpen" @click="fabOpen = !fabOpen"><i class="ic i-plus" aria-hidden="true"></i></button>
        </div>

        <!-- 링크로 장소 추가 시트 -->
        <LinkAddSheet v-if="linkOpen" :trip-id="live.tripId.value" :position="live.position.value" @close="linkOpen = false" @added="onLinkAdded" />

        <!-- 넣을 순서 정하기 시트 ([일정에 넣기]를 누르면). AI 패널 자리에 띄우고 패널은 숨기기만 해요 (닫으면 대화·검색 결과 그대로) -->
        <InsertSlotSheet
          v-if="slotPlace"
          :trip-id="live.tripId.value"
          :position="live.position.value"
          :place="slotPlace"
          :stops="remainingStops"
          :from-name="currentStop ? currentStop.name : '지금 위치'"
          :first-no="slotFirstNo"
          @route="onSlotRoute"
          @slot="slotIndex = $event"
          @added="onSlotAdded"
          @close="closeSlotSheet"
        />
        <!-- 비슷한 근처 가게 찾기 패널 (놓침 카드에서 엶): 지도 아래 패널 + 지도 핀 -->
        <SimilarSearch
          v-if="adding && similarStop"
          v-model:picked-id="nearPickedId"
          :trip-id="live.tripId.value"
          :position="live.position.value"
          :stop="similarStop"
          :next-fixed="similarNext"
          start-on-route
          @results="onNearResults"
          @added="onAdded"
          @close="closeNear"
        />

        <template v-else>
          <!-- AI 채팅 패널 -->
          <!-- 자리 고르기 중에는 숨기기만 (AskPanel은 뿌리 요소가 둘이라 v-show를 감싸는 div에) -->
          <div v-if="asking" v-show="!slotPlace">
            <AskPanel :initial-draft="askDraft" :cafe-near="askCafeNear" :me="mePoint || { x: 195, y: 300 }" :late="isLate" :trip-id="live.tripId.value" :position="live.position.value" @close="asking = false; askCafeNear = null" @add="onAskAdd" :selected="askPickedId" :chat-key="chatKey(live.trip.value)" :planned="plannedPlaceIds" @choose="openSlotSheet" @found="onAskFound" @pick="askPickedId = $event" />
          </div>
          <div v-else class="quick live-quick" data-sheet-follow role="group" aria-label="트리피에게 묻기와 결제 메모">
            <button type="button" class="chip chip--sm chip--add live-chip" data-tour="ask" aria-label="어디 갈까? 트리피에게 갈 곳 물어보기" @click="openAsk"><span class="live-chip__ic live-chip__ic--ai" aria-hidden="true"><img src="/img/trippie-favicon.png" alt="" class="live-chip__img" draggable="false" /></span>어디 갈까?</button>
            <!-- [결제 메모] 칩: 화면은 ⑤ PayMemoView (/live/pay) -->
            <RouterLink to="/live/pay" class="chip chip--sm chip--add live-chip" data-tour="pay"><span class="live-chip__ic live-chip__ic--pay" aria-hidden="true"><i class="ic ic--s i-receipt"></i></span>결제 메모</RouterLink>
          </div>

          <!-- 아래 시트: 큰 글자(떠날 시각·남은 시간) + 오늘 일정 카드 줄 -->
          <BottomSheet v-if="!asking" class="sheet--peek live-sheet" data-tour="sheet" :aria-label="doneCount ? '다음 일정' : '오늘 일정'">
            <div class="live-head" data-drag>
              <div style="flex: 1 1 120px; min-width: 0">
                <p class="t-cap">{{ head.cap }}</p>
                <p class="t-big tn" :class="head.cls" style="margin: 0">
                  {{ head.big }}
                  <span v-if="head.strong" class="live-head__strong">{{ head.strong }}</span>
                  <span v-if="head.small" class="t-cap tn">{{ head.small }}</span>
                </p>
              </div>
              <span v-if="fixedBadge" class="badge" :class="fixedBadge.cls"><i class="ic ic--s i-lock" aria-hidden="true"></i>{{ fixedBadge.text }}</span>
            </div>

            <button v-if="selectedMealFixed && !isLostOpen" type="button" class="btn btn--secondary btn--md" style="align-self: flex-start" @click="manualLostId = selectedMealFixed.id">못 가게 됐어요</button>
            <LiveCards :cards="cards" :selected="selected" :auto-focus="devMode.isOn" :focus="cardFocus" @pick="pickCard" @seg="segCard = $event" @scrolled="onCardScrolled" show-end :is-day-end="!!nextDayNo" @end="onEndCard" />

            <p v-if="status.weather" class="t-cap live-event"><i class="ic ic--s i-info" aria-hidden="true"></i>{{ status.weather.time }}부터 비</p>
          </BottomSheet>

          <div v-if="!asking" class="cta cta--white" style="box-shadow: none">
            <div v-if="nextDayNo && remainingStops.length === 0" class="cta__row">
              <RouterLink :to="'/trips/today?id=' + live.tripId.value + '&back=/live'" class="btn btn--secondary btn--lg">일정 보기</RouterLink>
              <RouterLink :to="'/trips/today?id=' + live.tripId.value + '&day=' + nextDayNo + '&back=/live'" class="btn btn--primary btn--lg"><i class="ic i-calendar" aria-hidden="true"></i>{{ nextDayNo }}일차 일정 보기</RouterLink>
            </div>
            <div v-else-if="isAllDone" class="cta__row">
              <RouterLink :to="'/trips/today?id=' + live.tripId.value + '&back=/live'" class="btn btn--secondary btn--lg">일정 보기</RouterLink>
              <button type="button" class="btn btn--primary btn--lg" :disabled="isFinishing" @click="finish"><i class="ic i-flag" aria-hidden="true"></i>여행 마치기</button>
            </div>
            <div v-else class="cta__row">
              <RouterLink v-if="isLate" to="/live/delay" class="btn btn--secondary btn--lg">대안 보기</RouterLink>
              <RouterLink v-else :to="'/plan/edit?id=' + live.tripId.value" class="btn btn--secondary btn--lg"><i class="ic i-edit" aria-hidden="true"></i>일정 변경</RouterLink>
              <!-- 시연 한강버스 타는 중이면 [길 안내] 화면 대신 이 화면에서 배 길을 따라가요 (길 안내 화면은 지하철 길이라 점이 따로 움직여서) -->
              <button v-if="demoRide" type="button" class="btn btn--primary btn--lg" @click="showToast('한강버스 길로 가는 중이에요 · 지도에서 따라가요')"><i class="ic i-route" aria-hidden="true"></i>길 안내</button>
              <RouterLink v-else to="/live/route" class="btn btn--primary btn--lg"><i class="ic i-route" aria-hidden="true"></i>길 안내</RouterLink>
            </div>
          </div>

          <SegSheet v-if="segCard && segFrom && segTo" :from="segFrom" :to="segTo" :leg="segCard.leg" :current="segMode" :is-saving="isSavingMode" @mode="changeSegMode" @close="segCard = null" />
        </template>
      </template>
    </div>
  </div>
</template>

<style>
/* 여행 끝내기 확인 창: 트리피 뒤로 은은한 빛 + 작은 색 점(축하), 글은 가운데 */
.end-modal { align-items: stretch; text-align: center; padding-top: 16px; }
.end-modal__art { position: relative; height: 190px; display: flex; align-items: flex-end; justify-content: center; }
.end-modal__art::before { content: ''; position: absolute; left: 50%; top: 18px; width: 7px; height: 7px; border-radius: 50%; box-shadow: -112px 34px 0 #F2C230, -84px 0 0 var(--coral), -128px 104px 0 var(--navy), 104px 6px 0 #8CC63F, 126px 78px 0 #F2C230, 84px 128px 0 var(--coral), -96px 150px 0 #8CC63F; opacity: .85; }
.end-modal__glow { position: absolute; left: 50%; bottom: 0; width: 230px; height: 190px; transform: translateX(-50%); border-radius: 50%; background: radial-gradient(closest-side, var(--navy-soft) 0, var(--navy-soft) 62%, rgba(232, 238, 248, 0) 100%); }
.end-modal__img { position: relative; width: 220px; height: 182px; object-fit: contain; transform-origin: 30% 100%; animation: endTrippieBob 2.6s ease-in-out infinite; }
.end-modal__text { display: flex; flex-direction: column; align-items: center; gap: 6px; }
.end-modal__eyebrow { font-size: 14px; line-height: 20px; font-weight: 700; color: var(--coral-ink); }
.end-modal__desc { margin: 0; font-size: 15px; line-height: 22px; color: var(--ink-muted); }
@keyframes endTrippieBob { 0%, 100% { transform: translateY(0); } 50% { transform: translateY(-4px); } }
@media (prefers-reduced-motion: reduce) { .end-modal__img { animation: none; } }
.scr-Live .noti { padding-right: 46px; } /* 닫기(X) 자리를 비움 */
.scr-Live .noti .noti__meta > span { visibility: hidden; } /* "지금" 대신 알림이 생긴 시각을 옆에 따로 (지난 알림이 지금 일처럼 안 보이게) */
.live-noti-at { position: absolute; top: 62px; right: 52px; z-index: 56; font-size: 12px; line-height: 16px; color: var(--ink-muted); font-variant-numeric: tabular-nums; pointer-events: none; }
.live-noti-x { position: absolute; top: 58px; right: 16px; z-index: 56; display: grid; place-items: center; width: 28px; height: 28px; padding: 0; border: 0; border-radius: 50%; background: rgba(24, 33, 58, 0.08); color: var(--ink-muted); cursor: pointer; }
.scr-Live .live-msg { padding-top: 96px; }
.scr-Live .live-fab { position: absolute; right: 16px; top: 380px; z-index: 6; } /* + 가운데는 예전(52px, 376px)과 같은 높이 */
.scr-Live .live-fab__me { position: absolute; left: 0; bottom: calc(100% + 10px); width: 44px; height: 44px; padding: 0; border: 0; border-radius: 50%; display: flex; align-items: center; justify-content: center; color: #2F7BEA; background: #fff; box-shadow: 0 2px 8px rgba(24, 33, 58, .25); cursor: pointer; transition: opacity .18s, transform .18s; }
.scr-Live .live-fab__me.is-hidden { opacity: 0; transform: translateY(16px) scale(.8); pointer-events: none; }
.scr-Live .live-fab-dim { position: absolute; inset: 0; z-index: 5; background: rgba(24, 33, 58, .22); }
.scr-Live .live-fab__main { width: 44px; height: 44px; border: 0; border-radius: 50%; display: flex; align-items: center; justify-content: center; color: #fff; background: var(--navy); box-shadow: 0 6px 16px rgba(24, 33, 58, .3); cursor: pointer; transition: transform .18s, background .18s; }
.scr-Live .live-fab__main.is-open { transform: rotate(45deg); } /* 열려도 같은 남색 (검정으로 바뀌면 색이 하나 더 늘어서) */
.scr-Live .live-fab__list { position: absolute; right: 0; bottom: calc(100% + 10px); display: flex; flex-direction: column; align-items: flex-end; gap: 8px; }
.scr-Live .live-fab__item { display: flex; align-items: center; gap: 8px; padding: 0; border: 0; background: none; font: inherit; cursor: pointer; white-space: nowrap; }
/* [+] 메뉴 디자인
   - 작은 버튼: 파랑 계열(하늘·파랑·남청) 동그라미 + 흰 아이콘, 위쪽이 살짝 밝은 그라데이션으로 입체감
   - 메인 [+]: 남색. 색을 한 계열로 맞춰요 (인스타 그라데이션·초록·검정은 안 써요)
   - 작은 버튼은 40px로 메인(44px)보다 조금 작게 → 무엇이 메인인지 보이게
   - 가운데 줄이 맞게 작은 버튼을 오른쪽 2px 띄워요 */
.scr-Live .live-fab__text { padding: 7px 12px; border-radius: 999px; font-size: 13px; font-weight: 600; color: var(--ink); background: #fff; box-shadow: 0 2px 8px rgba(24, 33, 58, .14); }
.scr-Live .live-fab__ic { width: 40px; height: 40px; margin-right: 2px; border-radius: 50%; display: flex; align-items: center; justify-content: center; color: #fff; box-shadow: 0 3px 10px rgba(24, 33, 58, .22); transition: transform .15s; }
.scr-Live .live-fab__ic--link { background: linear-gradient(160deg, #3FA6DC, var(--sky)); }
.scr-Live .live-fab__ic--plan { background: linear-gradient(160deg, #4A86E8, #2F6BD0); }
.scr-Live .live-fab__ic--share { background: linear-gradient(160deg, #4F74C2, var(--focus-ring)); }
.scr-Live .live-fab__item:hover .live-fab__ic, .scr-Live .live-fab__item:focus-visible .live-fab__ic { transform: scale(1.06); }
@media (prefers-reduced-motion: reduce) { .scr-Live .live-fab__ic { transition: none; } }
.scr-Live .live-chip { font-weight: 600; height: 34px; padding-left: 10px; padding-right: 10px; gap: 3px; font-size: 13px; letter-spacing: -.02em; }
/* 지도 앱 칩처럼 흰 바탕 + 겹 그림자, 글씨는 진하게 (아이콘 색만 칩마다 다르게) */
.scr-Live .live-quick .live-chip { border: 0; padding-left: 5px; padding-right: 10px; gap: 4px; background: #fff; color: var(--ink); box-shadow: 0 0 0 1px rgba(24, 33, 58, .05), 0 1px 2px rgba(24, 33, 58, .08), 0 4px 12px rgba(24, 33, 58, .12); }
.scr-Live .live-quick .live-chip:hover { background: var(--surface); }
/* 아이콘은 연한 색 동그라미 안에 (AI는 트리피 얼굴 · 결제는 남색) */
.scr-Live .live-chip__ic { flex: none; display: inline-flex; align-items: center; justify-content: center; width: 22px; height: 22px; border-radius: 50%; }
.scr-Live .live-chip__ic .ic { width: 13px; height: 13px; }
/* [어디 갈까?] 칩 아이콘 = 트리피 얼굴 (AI 채팅창 프로필과 같은 그림) */
.scr-Live .live-chip__ic--ai { overflow: hidden; background: var(--sky-soft); box-shadow: inset 0 0 0 1px var(--sky-line); }
.scr-Live .live-chip__img { width: 100%; height: 100%; object-fit: cover; -webkit-user-drag: none; }
.scr-Live .live-chip__ic--pay { background: var(--navy-soft); color: var(--navy); } /* 결제 메모: 연한 남색 동그라미 */
.scr-Live .live-quick { position: absolute; top: 392px; left: 0; right: 58px; z-index: 2; gap: 5px; padding-left: 12px; padding-right: 4px; }
.scr-Live .live-sheet { top: 440px; padding: 8px 0 0; gap: 12px; }
.scr-Live .live-head { display: flex; flex-wrap: wrap; align-items: flex-end; gap: 12px; padding: 0 16px; } /* 배지가 길면(스시이세이 롯데백화점…) 왼쪽 글자를 세로로 쌓지 않고 배지가 아래 줄로 */
.rest-pop { position: absolute; inset: 0; z-index: 58; display: grid; place-items: center; padding: 24px; background: rgba(15, 20, 35, 0.45); }
.rest-pop__card { width: 100%; max-width: 320px; display: flex; flex-direction: column; align-items: center; gap: 10px; padding: 22px 18px 18px; border-radius: 20px; background: var(--surface-raised); box-shadow: 0 16px 40px -8px rgba(24, 33, 58, 0.45); text-align: center; }
.rest-pop__title { font-size: 18px; line-height: 26px; color: var(--ink); }
/* 카드 핵심을 색으로: 남는 시간은 초록, 경고 알림은 주황 제목 + 왼쪽 띠 */
.rest-pop__good { color: var(--success); }
.scr-Live .noti--warn { box-shadow: inset 4px 0 0 var(--warning), 0 8px 24px rgba(24, 33, 58, 0.18); }
.scr-Live .noti--warn .noti__t { color: var(--warning); }
.rest-pop__text { font-size: 14px; line-height: 20px; color: var(--ink-muted); margin-bottom: 6px; }
/* 시트 머리: 위 한 줄(어디까지) 회색 작게 → 도착 시각 크게 → '도착 예정'은 회색 보조 글씨 */
.scr-Live .live-head .t-cap { font-size: 13px; line-height: 18px; color: var(--ink-muted); }
.scr-Live .live-head .t-big { font-size: 28px; line-height: 36px; letter-spacing: -.03em; }
.scr-Live .live-head__strong { margin-left: 4px; font-size: 14px; font-weight: 600; letter-spacing: 0; color: var(--ink-muted); }
.scr-Live .live-pill { position: absolute; top: 112px; left: 16px; z-index: 3; }
</style>
