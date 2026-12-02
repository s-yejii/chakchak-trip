<script setup>
// ⑤ 웹 회고 3D 지도 (11/13): 유니티로 만든 3D 지도(WebGL)를 이 칸에 띄움
//   유니티 빌드 파일은 public/unity3d/ 에 둠 (Build/webgl.* + StreamingAssets/시연 자료)
//   tripData를 주면 그 여행 지도 자료(웹이 만든 JSON + 바닥 사진)를 그림 (landscape/unityTrip.js가 만듦)
//   tripUrl을 주면 그 주소의 .json + .jpg를 받아 그림
//   유니티 쪽 받는 곳: RetroMap.LoadTrip, RoutePlayer.Play · Pause · Seek (unity/Assets/Scripts)
import { onMounted, onBeforeUnmount, ref, watch } from 'vue'

const props = defineProps({
  tripUrl: { type: String, default: '' }, // 여행 지도 자료 주소 (확장자 빼고). 예: '/trips3d/1722'
  tripData: { type: Object, default: null }, // 웹이 만든 지도 자료 { json, photo(base64) }
  statusText: { type: String, default: '' }, // 지도 자료를 만드는 중이면 그 안내 글
  isCesium: { type: Boolean, default: false }, // 세슘 빌드(public/unity3d-cesium/)를 띄울지 (11/19부터 기본)
})
const emit = defineEmits(['ready', 'fail', 'photo-pin']) // ready: 3D가 다 뜸 (부모가 재생 시각·시점을 넘기게) / fail: 못 띄움 (부모가 기본 3D로 바꾸게)

const LOAD_TIMEOUT_MS = 90000 // 이만큼 지나도 3D가 안 뜨면 실패로 봄 (세슘 빌드 82MB, 느린 인터넷도 생각해서 넉넉히)

const BUILD_FOLDER = props.isCesium ? '/unity3d-cesium' : '/unity3d'
const BUILD_URL = BUILD_FOLDER + '/Build/webgl'
const STREAMING_URL = BUILD_FOLDER + '/StreamingAssets'
// 3D 빌드 파일 버전 (12/1): 서버에 새 3D 빌드를 올릴 때마다 이 글자를 바꿈 (예: '?v=1203')
//   왜: 브라우저가 예전에 받아 둔 webgl.framework.js를 계속 쓰면 새로 받은 wasm과 안 맞아 3D가 바로 실패함 (12/1에 실제로 겪음)
//   주소 끝에 ?v=…가 붙으면 브라우저는 다른 파일로 보고 5개를 모두 새로 받음
const BUILD_VERSION = '?v=1201'
const canvas = ref(null)
const progress = ref(0)       // 불러오기 진행률 (0 ~ 100)
const isReady = ref(false)
const errorText = ref('')
let unity = null              // 유니티 프로그램 (createUnityInstance가 돌려줌)

// <script> 태그로 유니티 로더 파일을 한 번만 불러옴
function loadScript(src) {
  return new Promise((resolve, reject) => {
    const script = document.createElement('script')
    script.src = src
    script.onload = resolve
    script.onerror = () => reject(new Error('3D 지도 파일을 못 불러왔어요'))
    document.body.appendChild(script)
  })
}

let failTimer = null

onMounted(async () => {
  failTimer = setTimeout(() => {
    if (!isReady.value) emit('fail') // 너무 오래 걸림
  }, LOAD_TIMEOUT_MS)
  try {
    if (!window.createUnityInstance) await loadScript(BUILD_URL + '.loader.js' + BUILD_VERSION)
    const config = {
      dataUrl: BUILD_URL + '.data' + BUILD_VERSION,
      frameworkUrl: BUILD_URL + '.framework.js' + BUILD_VERSION,
      codeUrl: BUILD_URL + '.wasm' + BUILD_VERSION,
      streamingAssetsUrl: STREAMING_URL,
      companyName: 'tripbiseo',
      productName: 'retro3d',
      productVersion: '1',
    }
    if (props.isCesium) config.workerUrl = BUILD_URL + '.worker.js' + BUILD_VERSION // 세슘 빌드는 여러 스레드를 써서 일꾼(worker) 파일이 하나 더 있음
    unity = await window.createUnityInstance(canvas.value, config, (rate) => {
      progress.value = Math.round(rate * 100)
    })
    isReady.value = true
    clearTimeout(failTimer)
    if (props.tripUrl) unity.SendMessage('RetroMap', 'LoadTrip', props.tripUrl)
    sendTripData()
  } catch (e) {
    clearTimeout(failTimer)
    errorText.value = e.message
    emit('fail') // 파일을 못 받았거나 브라우저가 못 돌림
  }
})

// 웹이 만든 지도 자료를 유니티에 넘김 (유니티가 뜬 뒤 + 자료가 다 만들어진 뒤, 둘 다 됐을 때 한 번)
let isSent = false
function sendTripData() {
  if (!unity || !props.tripData || isSent) return
  isSent = true
  unity.SendMessage('RetroMap', 'LoadJson', props.tripData.json)
  unity.SendMessage('RetroMap', 'LoadGroundPhoto', props.tripData.photo)
  emit('ready') // 부모가 지금 재생 시각·시점을 넘기게
}
watch(() => props.tripData, sendTripData)

onBeforeUnmount(() => {
  clearTimeout(failTimer)
  if (unity) unity.Quit() // 화면을 떠나면 유니티를 끄고 메모리를 돌려줌
})

// 재생 조종 (부모 화면이 부름)
function play() {
  if (unity) unity.SendMessage('RetroMap', 'Play')
}
function pause() {
  if (unity) unity.SendMessage('RetroMap', 'Pause')
}
// minute: 여행 시작부터 몇 분째로 옮기기
function seek(minute) {
  if (unity) unity.SendMessage('RetroMap', 'Seek', minute)
}
// 웹 재생 시각 그대로 (첫날 0시부터 몇 분째. 예: 1일차 11:30 = 690). 3D는 혼자 재생하지 않고 이 시각만 보여 줌
function seekClock(minutes) {
  if (unity) unity.SendMessage('RetroMap', 'SeekClock', minutes)
}
// 시점: 'top' = 위에서 따라가기, 'street' = 내비(사람 눈높이)
function setView(view) {
  if (unity) unity.SendMessage('RetroMap', 'SetView', view)
}
// 따라가기 켜기·끄기
function setFollow(isOn) {
  if (unity) unity.SendMessage('RetroMap', 'SetFollow', isOn ? 1 : 0)
}

// 밤낮 바뀜 켜기·끄기 (끄면 늘 그날 낮 하늘)
function setDayNight(isOn) {
  if (unity) unity.SendMessage('RetroMap', 'SetDayNight', isOn ? 1 : 0)
}
// 위에서 보기 가까이(1)·멀리(-1)
function zoom(direction) {
  if (unity) unity.SendMessage('RetroMap', 'Zoom', direction)
}

// 재생 중 사진 자리 핀 (12/1 피드백): 그 자리에 주황 핀을 꽂음. 유니티가 핀 꼭대기의 화면 자리를 photo-pin으로 알려 줌
//   핀은 세슘 빌드에만 있음 (기본 3D 빌드에 보내면 받을 곳이 없다는 오류가 나서 세슘일 때만)
function showPhotoPin(lng, lat) {
  if (unity && props.isCesium) unity.SendMessage('RetroMap', 'ShowPhotoPin', lng + ',' + lat)
}
function hidePhotoPin() {
  if (unity && props.isCesium) unity.SendMessage('RetroMap', 'ShowPhotoPin', '')
}
// 유니티(PhotoPin.jslib)가 매 프레임 부르는 함수: x·y는 화면 비율(0~1), isFront는 카메라 앞이면 1
window.onUnityPhotoPin = (x, y, isFront) => emit('photo-pin', { x: x, y: y, isFront: isFront === 1 })
onBeforeUnmount(() => {
  window.onUnityPhotoPin = null
})

defineExpose({ play, pause, seek, seekClock, setView, setFollow, setDayNight, zoom, showPhotoPin, hidePhotoPin })
</script>

<template>
  <div class="unity3d">
    <!-- id가 꼭 있어야 함: 유니티가 "#id"로 이 그림판을 찾아 키보드를 연결함 (없으면 90%에서 멈춤) -->
    <canvas id="unity-canvas" ref="canvas" class="unity3d-canvas" tabindex="-1" />
    <div v-if="!isReady || statusText" class="unity3d-cover">
      <p v-if="errorText">{{ errorText }}</p>
      <p v-else-if="statusText">{{ statusText }}</p>
      <p v-else>3D 지도 불러오는 중 {{ progress }}%</p>
    </div>
  </div>
</template>

<style scoped>
.unity3d {
  position: relative;
  width: 100%;
  height: 100%;
  background: #1c2433;
}
.unity3d-canvas {
  width: 100%;
  height: 100%;
  display: block;
}
.unity3d-cover {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #e8ecf2;
  font-size: 15px;
}
</style>
