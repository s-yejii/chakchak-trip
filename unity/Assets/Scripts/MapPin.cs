// 지도 핀 (12/1 피드백: 기둥 + 공 모양을 빼고 지도 앱의 물방울 핀처럼)
//   석진이 준 3D 핀 모델(Resources/MapPinModel.obj: 위가 Y, 뾰족한 끝이 (0,0,0), 키 1)을 땅에 세움
//   모델이 얇은 판 모양이라, 늘 카메라 쪽을 보게 세로축으로만 돌림 (똑바로 선 채로) → 어느 방향에서 봐도 핀 모양이 보임
using System.Collections.Generic;
using UnityEngine;

public class MapPin : MonoBehaviour
{
    private const string MODEL_PATH = "MapPinModel"; // Assets/Resources/MapPinModel.obj (확장자 빼고)
    private const float GLOSS = 0.6f;            // 반짝임 (모델 재질 파일의 Ks 0.6과 비슷하게)
    private const float GLOW = 0.25f;            // 스스로 내는 빛 세기 (밤에도 핀이 보이게)

    private static Mesh pinMesh; // 모델 모양 (한 번만 읽어 두고 모든 핀이 같이 씀)
    private static readonly Dictionary<Color, Material> materials = new Dictionary<Color, Material>(); // 색마다 재질 하나

    // 핀 하나 세우기: foot = 뾰족한 끝이 닿을 땅 자리, size = 핀 키(m), color = 핀 색
    public static GameObject Make(Transform parent, string name, Vector3 foot, float size, Color color)
    {
        GameObject pin = new GameObject(name);
        pin.transform.SetParent(parent, false);
        pin.transform.position = foot;                 // 모델의 끝이 (0,0,0)이라 땅 자리에 그대로 두면 끝이 땅에 닿음
        pin.transform.localScale = Vector3.one * size; // 모델 키가 1이라 size배 하면 키가 size m
        pin.AddComponent<MeshFilter>().sharedMesh = PinMesh();
        pin.AddComponent<MeshRenderer>().sharedMaterial = MaterialOf(color);
        pin.AddComponent<MapPin>();
        return pin;
    }

    // 카메라가 움직인 뒤에 핀을 카메라 쪽으로 돌림. 높이(y)는 빼서 옆으로만 돌고 기울지는 않음
    private void LateUpdate()
    {
        if (Camera.main == null) return;
        Vector3 away = transform.position - Camera.main.transform.position; // 카메라 → 핀 방향
        away.y = 0;
        if (away.sqrMagnitude > 0.01f) transform.rotation = Quaternion.LookRotation(away); // 핀의 넓은 면이 카메라를 봄
    }

    private static Mesh PinMesh()
    {
        if (pinMesh != null) return pinMesh;
        GameObject model = Resources.Load<GameObject>(MODEL_PATH); // .obj는 유니티가 모델(GameObject)로 읽어 둠
        pinMesh = model.GetComponentInChildren<MeshFilter>().sharedMesh;
        return pinMesh;
    }

    private static Material MaterialOf(Color color)
    {
        if (materials.ContainsKey(color)) return materials[color];
        Material material = new Material(Shader.Find("Standard")); // 빛·그림자를 받는 기본 재질
        material.color = color;
        material.SetFloat("_Glossiness", GLOSS);
        material.EnableKeyword("_EMISSION"); // 스스로 빛나기 켬 (빌드에 들어 있는 조합)
        material.SetColor("_EmissionColor", color * GLOW);
        materials[color] = material;
        return material;
    }
}
