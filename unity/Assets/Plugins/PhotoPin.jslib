// 유니티(PhotoPin.cs)가 부르는 자바스크립트 함수 (12/1)
//   사진 핀 꼭대기의 화면 자리를 웹 페이지에 넘김 → 웹 회고(RetroUnityMap.vue)가 window.onUnityPhotoPin을 걸어 둠
mergeInto(LibraryManager.library, {
  ReportPhotoPin: function (x, y, isFront) {
    if (window.onUnityPhotoPin) window.onUnityPhotoPin(x, y, isFront);
  },
});
