// 일정 카카오톡 공유 (④ 11/19): ① 공유 링크(/s/코드, 로그인 없이 열림)를 카카오톡 피드로 보내요. 카카오를 못 쓰면 링크 복사
//   여행 중 화면 [일정 공유]와 바뀐 일정 화면 [카카오톡으로 공유]가 같이 써요 (예전엔 바뀐 일정 화면만 가짜 공유 창이었어요)
import { createShareLink } from '@/api/members'
import { devMode } from '@/utils/devMode'
import { preloadKakao, shareToKakao } from '@/utils/kakaoShare'

// 공유 링크 앞주소: 폰에서 열리게 터널 주소(frontend/.env.local의 VITE_SHARE_BASE_URL)가 있으면 그것, 없으면 지금 주소
const SHARE_BASE_URL = import.meta.env.VITE_SHARE_BASE_URL || location.origin
// 카톡 카드 사진: 트리피 깃발(800×400, public/img/share-card.png). 카카오는 인터넷 주소 사진만 가져가서
//   카카오 서버에 올려 둔 주소를 기본값으로 써요 (localhost에서도 사진이 나옴). 바꾸려면 .env.local의 VITE_SHARE_IMAGE_URL
const KAKAO_SHARE_IMAGE = 'https://k.kakaocdn.net/dn/b1Y1c5/dJMcacyzq5v/b2FTQQoOkwVRXEqo7MQyA0/kakaolink40_original.png'
const SHARE_IMAGE_URL = import.meta.env.VITE_SHARE_IMAGE_URL || KAKAO_SHARE_IMAGE
const SHARE_IMAGE_WIDTH = 800
const SHARE_IMAGE_HEIGHT = 400

// 11/29 시연 피드백 "카톡 공유가 됐다 안 됐다": 누른 뒤에 SDK·공유 링크를 받으면 시간이 걸려서,
//   브라우저(특히 폰)가 '사용자가 누른 동작'이 아니라고 보고 공유 창·카톡 앱 열기를 막을 때가 있어요
//   → 시연 계정은 화면을 열 때 미리 받아 두고, 누르면 기다리지 않고 바로 열어요
const sharePaths = {} // 여행 번호 → 공유 링크 주소 (/s/코드). 여행마다 코드는 하나라 다시 받아도 같아요

/** 공유 준비: 카카오 SDK와 이 여행의 공유 링크를 미리 받아 둠 (시연 계정만) */
export function prepareShare(tripId) {
  if (!devMode.isOn || !tripId) return
  preloadKakao()
  if (sharePaths[tripId]) return
  createShareLink(tripId).then((link) => (sharePaths[tripId] = link.path)).catch(() => {}) // 못 받으면 누를 때 다시 받아요
}

/** 여행 일정을 카카오톡으로 보내기. 'kakao'(카톡 공유 창을 엶) 또는 'copied'(링크를 복사함)를 돌려줘요 */
export async function shareTrip(tripId, title, description, buttonTitle) {
  const path = sharePaths[tripId] || (await createShareLink(tripId)).path // 미리 받아 뒀으면 기다리지 않음
  return shareToKakao({
    title,
    description,
    imageUrl: SHARE_IMAGE_URL,
    imageWidth: SHARE_IMAGE_WIDTH,
    imageHeight: SHARE_IMAGE_HEIGHT,
    link: SHARE_BASE_URL + path,
    buttonTitle,
  })
}
