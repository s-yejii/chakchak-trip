package com.tripbiseo.live.service;

import java.util.List;

import org.springframework.stereotype.Component;

import com.tripbiseo.common.util.Geo;
import com.tripbiseo.live.dto.LeaveInfo;
import com.tripbiseo.live.dto.LiveAlert;
import com.tripbiseo.live.dto.StatusContext;
import com.tripbiseo.live.dto.WeatherInfo;
import com.tripbiseo.trip.dto.OpenInfo;
import com.tripbiseo.trip.dto.Stop;

/**
 * ④ 지금 상황(status)의 출발 알림(leave)과 화면 맨 위 알림(alert) 만들기.
 * StatusServiceImpl 안에서만 쓰는 도우미라 인터페이스 없이 @Component로 둠 (RouteClient와 같은 방식).
 * 숫자 계산은 StatusServiceImpl이 해서 StatusContext로 넘겨 주고, 여기서는 "뭐라고 알릴지"만 정해요.
 * 용어
 *  - 고정 일정(예약 칸): 시각을 꼭 지켜야 하는 칸 (KTX·회식 예약 등)
 *  - 느슨한 곳: 식당·카페·공원처럼 늦어도 뒤 일정이 밀리기만 하는 칸
 *  - 여유(slack, 분): 고정 일정 계획 시각 − 예상 도착. 음수면 지각
 *  - 알림 key: key가 같으면 다시 안 울려요. 끝에 숫자를 붙여 상황이 바뀔 때만 다시 울리게 해요
 */
@Component // Spring이 객체를 하나 만들어 두고, 필요한 곳(StatusServiceImpl)에 생성자 주입으로 넣어 줌
public class LiveAlertMaker {

    private static final int LEAVE_WINDOW_MIN = 10;  // 출발 시각 앞뒤 10분 안이면 출발 알림
    private static final int TIGHT_SLACK_MIN = 10;   // 고정 일정 여유가 이 이하면 "여유가 얼마 없어요"
    private static final int LEAVE_NOW_SLACK_MIN = 5; // 다음이 예약인 칸에서 여유가 이 분 이하면 "지금 안 나가면 늦어요" (늦기 전에 먼저 경고)
    private static final int LEAVE_SOON_MIN = 5;      // 출발 알림 묶음(step) 경계(분). 묶음은 10분 전·5분 전·지금·지남 4개, 묶음마다 한 번씩 울림
    private static final int LEAVE_PASSED_STEP = -1;  // 출발 시각이 지난 뒤 묶음
    private static final int DEMO_ROOMY_SLACK_MIN = 30; // 시연 계정만: 다음 예약까지 여유가 이 분보다 많으면 "출발해야 해요"를 안 냄

    /**
     * 출발 알림: 다음 칸이 예약(고정)이고 출발 시각 앞뒤 10분 안일 때만 (아니면 null)
     *  - 지금 어떤 칸에 있으면: 그 칸에서 떠날 시각 (도착 + 머묾)
     *  - 이동 중이면: 다음 칸에 계획 시각대로 닿으려면 떠나야 하는 시각 (계획 시각 − 이동 시간)
     */
    public LeaveInfo makeLeave(StatusContext context) {
        Stop current = context.getCurrent();
        Stop nextStop = context.getNextStop();
        int now = context.getNow();
        if (nextStop == null || !isFixed(nextStop)) {
            return null; // 출발 알림은 다음이 예약일 때만. 느슨한 곳은 늦어도 뒤 일정이 밀릴 뿐이에요
        }
        if (current != null) {
            int left = context.getLeaveAt() - now;
            if (context.isDemo() && CafeStay.isCafe(current.getCategory()) && (left <= 0 || left > LEAVE_SOON_MIN)) {
                return null; // 시연 계정만: 예약 앞 카페에선 "5분 전" 묶음에서만 알림 (10분 전·지금·지남은 안 냄)
            }
            if (context.isDemo() && isRoomy(context, nextStop)) {
                return null; // 시연 계정만: 다음 예약까지 여유가 30분보다 많으면 안 냄. 머묾이 끝났다고 예약 2시간 전에 "지금 출발해야 해요"가 뜨지 않게
            }
            return toLeave(current, context.getLeaveAt(), left, nextStop.getName(), true);
        }
        if (context.getMissedStops().contains(nextStop)) {
            return null;
        }
        if (hasLeftAStop(context.getTodayStops())) {
            return null; // 이미 앞 칸을 떠나 이동 중이면 "N분 뒤 출발해야 해요"는 안 냄 (가는 중인데 출발하라면 이상해서)
        }
        // 이동 중이면 eta = 지금 + 이동 시간이라, 이동 시간 = eta − 지금
        int moveMinutes = context.getEtaMap().get(nextStop.getId()) - now;
        int leaveAt = Geo.toMinutes(nextStop.getTime()) - moveMinutes;
        return toLeave(nextStop, leaveAt, leaveAt - now, nextStop.getName(), false);
    }

    /**
     * 화면 맨 위 알림 하나. 여러 개가 맞으면 우선순위가 가장 높은 것 하나만 보여 줘요.
     *   1. 못 닿음 (놓침 카드)
     *   2. 고정 일정 지각 (배너)
     *   3. 지금 안 나가면 늦음 (배너)
     *   4. 더 머묾
     *   5. 영업 끝·휴무·머묾 부족
     *   6. 출발
     *   7. 지난 일정
     *   8. 고정 일정 여유 10분 이하
     *   9. 비
     * 지연 알림은 고정 일정 기준으로만 내요. 앞 일정이 밀린 만큼은 고정 일정 예상 도착에 이미 들어 있어서,
     * 느슨한 다음 장소 지각(next-)까지 띄우면 같은 지연을 두 번 알리게 돼요.
     */
    public LiveAlert makeAlert(StatusContext context, LeaveInfo leave) {
        Stop current = context.getCurrent();
        Stop fixedStop = context.getFixedStop();
        Integer slack = context.getSlack();
        // 가장 빠른 방법으로도 고정 일정에 못 닿으면 "늦음" 대신 "놓침" (유예 0분)
        if (isLost(context)) {
            // 가운데 놓침 카드: 그대로 가기 / 빼고 다음으로 / 식당·카페면 비슷한 가게. 식당인지는 화면이 stops[].meal로 봐요
            return newAlert("lost-" + fixedStop.getId(), "danger", fixedStop.getName(), makeLostText(context, fixedStop));
        }
        // 고정 일정(KTX·예약) 지각은 가장 중요해서 앞쪽에 둬요. 도착 "목표" 시각을 같이 보여 줘서 기차를 놓친다고 오해하지 않게
        if (isLate(slack)) {
            // key 끝 숫자 = 늦은 분 ÷ 10. 10분 더 늦어질 때마다 바뀌어서 다시 알려 줘요 (12분 늦음 → 1, 25분 → 2)
            return newAlert("late-" + fixedStop.getId() + "-" + (-slack) / 10, "danger",
                    "지금대로면 " + fixedStop.getName() + " 도착 목표(" + fixedStop.getTime() + ")보다 " + Geo.toDuration(-slack) + " 늦어요",
                    "누르면 늦지 않는 대안을 볼 수 있어요");
        }
        if (isAtStopBeforeFixed(context) && slack != null && isMustLeaveNow(context)) {
            // 나갈 시각 전이라도 여유가 5분 이하면 출발 알림 대신 이 알림 (시연 [다음 장소로]의 출발 전 검사와 같은 기준)
            // 늦은 뒤에 알리면 이미 늦으니, 여유가 조금 남았을 때 먼저 경고해요
            // key가 late-로 시작해서 위쪽에 크게 다시 떠요
            return newAlert("late-soon-" + fixedStop.getId(), "danger",
                    "지금 나가지 않으면 " + fixedStop.getName() + " 도착 목표(" + fixedStop.getTime() + ")에 늦어요 · 여유 " + Geo.toDuration(slack),
                    "누르면 더 빨리 가는 대안을 볼 수 있어요");
        }
        if (isOverdue(context)) {
            // 머무는 시간이 지나면 한 번만 가볍게 알려요 (5분마다 반복하지 않음). 고정 일정에 늦게 되면 위 알림이 대신 떠요
            Stop nextStop = context.getNextStop();
            return newAlert("overdue-" + current.getId(), "warn",
                    current.getName() + "에서 나갈 시간이에요", nextStop == null ? "계획한 출발 시각이 지났어요" : "다음은 " + nextStop.getName() + "이에요");
        }
        LiveAlert closedAlert = makeClosedAlert(context);
        if (closedAlert != null) {
            return closedAlert;
        }
        if (leave != null) {
            return makeLeaveAlert(leave);
        }
        Stop missed = findMissedFixed(context);
        if (missed != null) {
            return newAlert("missed-" + missed.getId(), "warn",
                    missed.getName() + " 계획 시간이 지났어요", "아직 안 갔다면 '대안 보기'에서 빼거나 바꿀 수 있어요");
        }
        // 예약 바로 앞 칸이 예약에 맞춰 넣은 카페(CafeStay, 예약 5분 전 도착)면 여유가 적어도 계획대로라 경고 안 함
        if (slack != null && slack <= TIGHT_SLACK_MIN && !CafeStay.isFittedBefore(context.getTodayStops(), fixedStop, slack)) {
            return newAlert("tight-" + fixedStop.getId(), "warn",
                    fixedStop.getName() + "까지 여유가 " + Geo.toDuration(slack) + "뿐이에요", "다음 장소는 짧게 들르는 게 좋아요");
        }
        return makeRainAlert(context); // 다음 장소 지각(next-)은 알림 안 함 (위 설명)
    }

    /** 다음 경로 비 알림 (가장 낮은 순위). key에 비 시작 시각을 넣어 예보가 바뀌면 다시 울림 */
    private LiveAlert makeRainAlert(StatusContext context) {
        WeatherInfo weather = context.getWeather();
        if (weather == null || weather.getOutdoor().isEmpty()) {
            return null; // 비 소식이 없거나, 비 올 때 야외에 있을 곳이 없으면 알리지 않음
        }
        String what = weather.isSnow() ? "눈" : "비";
        String movable = findMovableOutdoor(context);
        if (movable != null) {
            // 돌발 ②: 날씨는 수시로 바뀌어서, 여행 중이 아니라 나가기 전 아침에 일정 바꾸기를 권해요
            return newAlert("rain-move-" + weather.getTime().replace(":", ""), "warn",
                    "오늘 날씨가 바뀌었어요 · " + weather.getTime() + "부터 " + what + " (강수확률 " + weather.getPop() + "%)",
                    "나가기 전에 일정을 바꿀까요? " + movable + "을(를) " + what + " 오기 전에 먼저 가는 일정이 '대안 보기'에 있어요");
        }
        return newAlert("rain-" + weather.getTime().replace(":", ""), "warn",
                weather.getTime() + "부터 " + what + " 소식이 있어요 (강수확률 " + weather.getPop() + "%)",
                String.join(", ", weather.getOutdoor()) + "에 있을 때예요. 우산을 챙기세요");
    }

    /** 비 맞을 야외 칸 중 아직 안 간 첫 곳 이름 (지금 있는 곳은 옮길 수 없어서 뺌). 없으면 null */
    private String findMovableOutdoor(StatusContext context) {
        WeatherInfo weather = context.getWeather();
        if (weather == null) {
            return null;
        }
        String currentName = context.getCurrent() == null ? null : context.getCurrent().getName();
        for (String name : weather.getOutdoor()) {
            if (!name.equals(currentName)) {
                return name;
            }
        }
        return null;
    }

    /**
     * 일정을 다시 짜는 게 좋은지 (화면에 지연 배너·'대안 보기'를 띄울지).
     * 이 중 하나라도 맞으면 true: 더 머묾 / 영업 끝·휴무·머묾 부족 / 고정 일정 지각 / 지난 일정 / 비 오기 전 옮길 야외.
     * makeAlert는 하나만 고르니까, 그 결과 대신 조건을 하나씩 다시 검사해요.
     * 출발 알림·여유 10분 이하는 다시 짤 일이 아니라서 빠져요.
     */
    public boolean isReplanNeeded(StatusContext context) {
        if (isOverdue(context)) {
            return true;
        }
        if (makeClosedAlert(context) != null) {
            return true;
        }
        if (isLate(context.getSlack())) {
            return true;
        }
        if (findMissedFixed(context) != null) {
            return true;
        }
        return findMovableOutdoor(context) != null; // 비 오기 전에 야외를 먼저
    }

    // makeAlert에서 쓰는 도우미

    /** 지금 칸에서 계획한 출발 시각이 지났는지 (더 머묾) */
    private boolean isOverdue(StatusContext context) {
        Stop nextStop = context.getNextStop();
        boolean isBeforeFixed = nextStop != null && isFixed(nextStop); // 다음이 예약일 때만 "나갈 시간"을 따짐 (느슨한 곳은 뒤 일정이 밀릴 뿐)
        return context.getCurrent() != null && isBeforeFixed && context.getNow() >= context.getLeaveAt();
    }

    /**
     * "지금 나가지 않으면 늦어요"를 띄울지.
     * 시연 계정: 지금 바로 나가도 여유가 5분 이하일 때만. 그 전에는 출발 알림("N분 뒤 출발해요")만 떠요.
     *   지금 나가면 도착 = 지금 + 이동 분(예약 도착 예상 − 떠날 시각).
     *   예) 예약 19:00, 이동 1분: 18:09에 나가면 18:10 도착 → 여유 50분이라 아직 경고 안 함
     * 일반 계정, 이동 분을 모를 때: 계획대로 갔을 때 여유가 5분 이하면.
     */
    boolean isMustLeaveNow(StatusContext context) {
        if (!context.isDemo()) {
            return context.getSlack() != null && context.getSlack() <= LEAVE_NOW_SLACK_MIN; // 일반 계정: 계획대로 갔을 때 여유로 판단
        }
        Stop fixedStop = context.getFixedStop();
        Integer eta = fixedStop == null || fixedStop.getId() == null ? null : context.getEtaMap().get(fixedStop.getId());
        if (eta == null || context.getLeaveAt() == null || fixedStop.getTime() == null) {
            return context.getSlack() != null && context.getSlack() <= LEAVE_NOW_SLACK_MIN; // 이동 분을 모르면 일반 계정과 같은 기준
        }
        // 11/29: 계획 출발 시각이 이미 지났으면 eta는 "지금 + 이동"이라, 계획 출발이 아니라 지금부터 빼야 해요
        //   (예: 계획 11:00, 지금 12:45, eta 13:32 → 이동 47분. 예전엔 152분으로 두 번 세서 여유 88분인데 "늦어요"가 떴어요)
        int travel = Math.max(0, eta - Math.max(context.getLeaveAt(), context.getNow()));
        int slackIfLeaveNow = Geo.toMinutes(fixedStop.getTime()) - (context.getNow() + travel);
        return slackIfLeaveNow <= LEAVE_NOW_SLACK_MIN;
    }

    /** 지금 어떤 칸에 있고, 다음 칸이 예약(고정)인지 */
    private boolean isAtStopBeforeFixed(StatusContext context) {
        Stop nextStop = context.getNextStop();
        return context.getCurrent() != null && nextStop != null && isFixed(nextStop);
    }

    /** 고정 일정에 가장 빠른 방법으로 지금 가도 늦는지 */
    private boolean isLost(StatusContext context) {
        return context.getFastestSlack() != null && context.getFastestSlack() < 0;
    }

    /** 오늘 이미 떠난 칸이 있는지 (있으면 지금은 다음 칸으로 이동 중) */
    static boolean hasLeftAStop(List<Stop> todayStops) {
        for (Stop stop : todayStops) {
            if (stop.getDepartedAt() != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * 놓침 카드 둘째 줄 문구.
     *   - 택시로도 늦음: "택시로 가도 늦어요"
     *   - 택시로 제시간: "택시로 가도 12:45 도착 (제시간 · 약 20,000원)" (시각·요금은 TMAP 실제 값, 요금을 모르면 요금만 뺌)
     *   - 택시 길을 못 받음: "가장 빠른 방법으로 가도 …보다 N분 늦어요"
     */
    String makeLostText(StatusContext context, Stop fixedStop) {
        Integer taxiArrive = context.getTaxiArrive();
        if (taxiArrive == null) {
            return "가장 빠른 방법으로 가도 " + toTimeWord(context) + "(" + fixedStop.getTime() + ")보다 " + Geo.toDuration(-context.getFastestSlack()) + " 늦어요";
        }
        int late = taxiArrive - Geo.toMinutes(fixedStop.getTime());
        if (late > 0) {
            return "택시로 가도 늦어요"; // 짧게 한마디만. 늦는 시각은 카드 첫 줄에 있어요 ("13:05 도착 · 35분 늦음")
        }
        String lateText = "제시간";
        String fare = context.getTaxiFare() == null || context.getTaxiFare() <= 0 ? "" : " · 약 " + String.format("%,d", context.getTaxiFare()) + "원";
        return "택시로 가도 " + Geo.toHhmm(taxiArrive) + " 도착 (" + lateText + fare + ")";
    }

    /** 놓침 문구의 시각 이름: 식당·카페·술집이면 "예약 시각", 그 밖(광장 등)은 "약속 시각" */
    private String toTimeWord(StatusContext context) {
        return context.isFixedMeal() ? "예약 시각" : "약속 시각";
    }

    /** 예약(고정) 일정인지 */
    private boolean isFixed(Stop stop) {
        return Boolean.TRUE.equals(stop.getFixed());
    }

    /** 계획 시각이 지났는데 안 간 예약(고정) 일정 첫 칸 (없으면 null). 느슨한 곳은 시간이 밀릴 뿐이라 안 봄 */
    private Stop findMissedFixed(StatusContext context) {
        for (Stop stop : context.getMissedStops()) {
            if (isFixed(stop)) {
                return stop;
            }
        }
        return null;
    }

    /** 고정 일정에 늦는지 (여유가 음수) */
    private boolean isLate(Integer slack) {
        return slack != null && slack < 0;
    }

    /** 계획대로 떠나도 다음 예약에 DEMO_ROOMY_SLACK_MIN보다 일찍 닿는가 (예상 도착을 모르면 false) */
    boolean isRoomy(StatusContext context, Stop nextStop) {
        Integer eta = context.getEtaMap().get(nextStop.getId());
        return eta != null && Geo.toMinutes(nextStop.getTime()) - eta > DEMO_ROOMY_SLACK_MIN;
    }

    /** 출발까지 남은 분이 −10~10 안이면 LeaveInfo (3분 뒤 출발 → 3, 2분 지남 → −2), 아니면 null */
    private LeaveInfo toLeave(Stop stop, int leaveAt, int minutesLeft, String to, boolean isAtStop) {
        if (Math.abs(minutesLeft) > LEAVE_WINDOW_MIN) {
            return null;
        }
        LeaveInfo leave = new LeaveInfo();
        leave.setStopId(stop.getId());
        leave.setName(stop.getName());
        leave.setLeaveAt(Geo.toHhmm(leaveAt));
        leave.setMinutesLeft(minutesLeft);
        leave.setTo(to);
        leave.setAtStop(isAtStop);
        return leave;
    }

    /**
     * 영업 알림 (남은 칸 중 첫 번째 하나, 없으면 null)
     *  - 도착할 때 닫힘·휴무: danger
     *  - 열려 있지만 머무는 시간을 다 못 채움: warn
     */
    private LiveAlert makeClosedAlert(StatusContext context) {
        for (Stop stop : context.getTodayStops()) {
            OpenInfo open = context.getOpenMap().get(stop.getId());
            if (open == null) {
                continue; // 남은 칸이 아니거나 영업 정보를 모름
            }
            if (Boolean.FALSE.equals(open.getOpen())) {
                String reason = open.getClosedReason() == null ? "도착할 때 문을 닫아요" : open.getClosedReason();
                return newAlert("closed-" + stop.getId(), "danger", stop.getName() + ": " + reason,
                        "도착 예상 " + Geo.toHhmm(context.getEtaMap().get(stop.getId())) + " — '대안 보기'로 다른 곳을 찾아보세요");
            }
            if (isTooShort(open, stop)) {
                return newAlert("closed-" + stop.getId() + "-short", "warn", stop.getName() + ": " + open.getCloseAt() + "에 닫아요",
                        "도착 후 " + Geo.toDuration(open.getMinutesLeft()) + "밖에 못 있어요. '대안 보기'로 다른 곳을 찾아보세요");
            }
        }
        return null;
    }

    /** 열려 있지만 닫을 때까지 남은 시간이 머무는 시간보다 짧은가 */
    private boolean isTooShort(OpenInfo open, Stop stop) {
        int stay = stop.getStay() == null ? 0 : stop.getStay();
        return Boolean.TRUE.equals(open.getOpen()) && open.getMinutesLeft() != null && open.getMinutesLeft() < stay;
    }

    /** 출발 알림. 묶음(10분 전·5분 전·지금·지남)을 key에 넣어, 묶음이 바뀔 때만 새로 울려요 (1분마다 울리면 시끄러워서) */
    private LiveAlert makeLeaveAlert(LeaveInfo leave) {
        int left = leave.getMinutesLeft();
        String title = Geo.toDuration(left) + " 뒤 출발해야 해요";
        if (left == 0) {
            title = "지금 출발해야 해요";
        } else if (left < 0) {
            title = "출발 시각이 " + Geo.toDuration(-left) + " 지났어요";
        }
        String text = leave.getName() + "에 계획대로 닿으려면 " + leave.getLeaveAt() + "에 출발";
        if (leave.isAtStop()) {
            text = leave.getName() + " 출발 " + leave.getLeaveAt() + (leave.getTo() == null ? "" : " → " + leave.getTo());
        }
        LiveAlert alert = newAlert("leave-" + leave.getStopId() + "-" + toLeaveStep(left), left > 0 ? "warn" : "danger", title, text);
        alert.setRepeat(true);
        return alert;
    }

    /** 출발 알림 묶음: 6~10분 전 = 10, 1~5분 전 = 5, 지금 = 0, 지남 = -1 (같은 묶음 안에서는 같은 알림이라 다시 안 울림) */
    private int toLeaveStep(int left) {
        if (left > LEAVE_SOON_MIN) {
            return LEAVE_WINDOW_MIN;
        }
        if (left > 0) {
            return LEAVE_SOON_MIN;
        }
        return left == 0 ? 0 : LEAVE_PASSED_STEP;
    }

    /** 알림 하나 만들기 */
    private LiveAlert newAlert(String key, String level, String title, String text) {
        LiveAlert alert = new LiveAlert();
        alert.setKey(key);
        alert.setLevel(level);
        alert.setTitle(title);
        alert.setText(text);
        return alert;
    }
}
