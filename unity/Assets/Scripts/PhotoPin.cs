// 재생 중 사진을 띄울 자리에 꽂는 핀 (12/1 피드백: "장소에 핀을 꽂아서 그 위에 사진을 보여 주기")
//   웹이 ShowPhotoPin("경도,위도")로 자리를 주면 빨간 지도 핀(MapPin, 석진이 준 3D 핀 모델)을 땅에 세우고,
//   핀 꼭대기가 화면 어디에 있는지 매 프레임 웹에 알려 줌 → 웹(Vue)이 그 자리 위에 동그란 사진을 띄움
//   사진 자체는 웹이 그림 (사진·영상 재생, 몇 초 보여 줄지는 웹이 원래 하던 대로)
//   같은 자리에 다녀온 곳 핀(남색)이 있으면 사진을 보여 주는 동안 잠깐 숨김 (핀 두 개가 겹쳐 보이지 않게)
using System.Collections.Generic;
using System.Globalization;
using System.Runtime.InteropServices;
using UnityEngine;

public class PhotoPin : MonoBehaviour
{
    private const float PIN_SIZE_M = 18f;     // 사진 핀 키 (다녀온 곳 핀 14m보다 조금 크게, 나무 위로 보이게)
    private const float SAME_PLACE_M = 5f;    // 다녀온 곳 핀이 이 거리 안이면 같은 자리로 봄
    private const double METERS_PER_DEGREE_LAT = 110540; // 웹 unityExport.js와 같은 값 (같은 자리에 꽂히게)
    private const double METERS_PER_DEGREE_LNG = 111320;
    private static readonly Color PIN_COLOR = new Color(0.86f, 0.12f, 0.08f); // 빨강 (핀 모델 재질 파일 map_pin.mtl의 색 그대로, 12/1 "좀 빨갛게")

    private GameObject pin; // 지금 꽂힌 핀 (없으면 null)
    private Vector3 top;    // 핀 꼭대기 자리 (사진을 붙일 곳)
    private readonly List<GameObject> hiddenPins = new List<GameObject>(); // 잠깐 숨긴 다녀온 곳 핀

#if UNITY_WEBGL && !UNITY_EDITOR
    // 웹 페이지의 함수를 부름 (Plugins/PhotoPin.jslib). DllImport: 유니티 밖(자바스크립트)에 있는 함수를 쓰겠다는 표시
    [DllImport("__Internal")] private static extern void ReportPhotoPin(float x, float y, int isFront);
#endif

    // 웹이 부름: "경도,위도" → 그 자리에 핀. 빈 글자면 핀을 치움
    public void ShowPhotoPin(string lngLat)
    {
        RemovePin();
        if (string.IsNullOrEmpty(lngLat)) return;
        RetroMap map = GetComponent<RetroMap>();
        if (map == null || map.Ground == null || map.Data == null) return; // 지도가 아직 안 그려졌으면 꽂을 수 없음

        string[] parts = lngLat.Split(',');
        double lng = double.Parse(parts[0], CultureInfo.InvariantCulture); // InvariantCulture: 소수점을 늘 "."으로 읽음
        double lat = double.Parse(parts[1], CultureInfo.InvariantCulture);
        double lngScale = METERS_PER_DEGREE_LNG * System.Math.Cos(map.Data.centerLat * System.Math.PI / 180);
        float x = (float)((lng - map.Data.centerLng) * lngScale);
        float z = (float)((lat - map.Data.centerLat) * METERS_PER_DEGREE_LAT);

        Vector3 foot = map.PinFootAt(x, z); // 땅 위, 건물에 걸치면 지붕 위 (다녀온 곳 핀과 같은 규칙)
        top = foot + Vector3.up * PIN_SIZE_M;
        pin = MapPin.Make(transform, "PhotoPin", foot, PIN_SIZE_M, PIN_COLOR);
        HideStopPinsNear(foot);
    }

    // 같은 자리의 다녀온 곳 핀(RetroMap이 만든 "Pins" 아래)을 잠깐 숨김
    private void HideStopPinsNear(Vector3 foot)
    {
        Transform pins = transform.Find("Pins");
        if (pins == null) return;
        foreach (Transform stopPin in pins)
        {
            Vector3 gap = stopPin.position - foot;
            gap.y = 0; // 높이는 빼고 땅 위 거리만
            if (gap.magnitude > SAME_PLACE_M) continue;
            stopPin.gameObject.SetActive(false);
            hiddenPins.Add(stopPin.gameObject);
        }
    }

    // 사진 핀을 치우고, 숨겼던 다녀온 곳 핀을 다시 보이게
    private void RemovePin()
    {
        if (pin != null) Destroy(pin);
        pin = null;
        foreach (GameObject stopPin in hiddenPins)
        {
            if (stopPin != null) stopPin.SetActive(true); // 그사이 지도를 새로 그려 지워졌으면 건너뜀
        }
        hiddenPins.Clear();
    }

    // 카메라가 움직인 뒤(LateUpdate) 핀 꼭대기의 화면 자리를 웹에 알림
    //   x·y는 화면 비율 (0 = 왼쪽·위, 1 = 오른쪽·아래). 카메라 뒤에 있으면 isFront = 0
    private void LateUpdate()
    {
        if (pin == null || Camera.main == null) return;
        Vector3 screen = Camera.main.WorldToScreenPoint(top);
        int isFront = screen.z > 0 ? 1 : 0;
        float x = screen.x / Screen.width;
        float y = 1 - screen.y / Screen.height; // 유니티는 아래가 0, 웹은 위가 0이라 뒤집음
#if UNITY_WEBGL && !UNITY_EDITOR
        ReportPhotoPin(x, y, isFront);
#endif
    }
}
