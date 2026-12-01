package com.guanlan.scheduler.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guanlan.scheduler.common.BizException;
import com.guanlan.scheduler.dto.request.ConflictCheckRequest;
import com.guanlan.scheduler.dto.request.GenerateRequest;
import com.guanlan.scheduler.dto.request.ScheduleUpdateRequest;
import com.guanlan.scheduler.dto.response.ConflictVO;
import com.guanlan.scheduler.dto.response.SchedulePreviewVO;
import com.guanlan.scheduler.dto.response.ScheduleVO;
import com.guanlan.scheduler.entity.AuditLog;
import com.guanlan.scheduler.entity.Classroom;
import com.guanlan.scheduler.entity.ConstraintRule;
import com.guanlan.scheduler.entity.Course;
import com.guanlan.scheduler.entity.Schedule;
import com.guanlan.scheduler.entity.Teacher;
import com.guanlan.scheduler.entity.Term;
import com.guanlan.scheduler.mapper.AuditLogMapper;
import com.guanlan.scheduler.mapper.ClassroomMapper;
import com.guanlan.scheduler.mapper.ConstraintRuleMapper;
import com.guanlan.scheduler.mapper.CourseMapper;
import com.guanlan.scheduler.mapper.ScheduleMapper;
import com.guanlan.scheduler.mapper.TeacherMapper;
import com.guanlan.scheduler.mapper.TermMapper;
import com.guanlan.scheduler.service.schedule.SchedulerEngine;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.CourseInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Placement;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Result;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RoomInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RuleInput;
import com.guanlan.scheduler.service.schedule.model.WeekSpan;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 排课业务流程：generate（预览）→ confirm（事务落库）→ 微调（冲突检测 + 乐观锁）。
 *
 * <p>预览结果存 {@link PreviewCache}：Redis 优先、不可用时降级内存，TTL 30 分钟。
 * 业务接口不感知底层存储介质。</p>
 */
@Service
@RequiredArgsConstructor
public class ScheduleService {

    private final ScheduleMapper scheduleMapper;
    private final CourseMapper courseMapper;
    private final ClassroomMapper classroomMapper;
    private final TeacherMapper teacherMapper;
    private final ConstraintRuleMapper constraintRuleMapper;
    private final TermMapper termMapper;
    private final SchedulerEngine engine;
    private final ObjectMapper objectMapper;
    private final PreviewCache previewCache;
    private final AuditLogPublisher auditLogPublisher;

    /** 生成预览：只算不写库，返回 DRAFT + previewId。 */
    public SchedulePreviewVO generate(GenerateRequest req) {
        Term term = termMapper.selectById(req.getTermId());
        if (term == null) throw new BizException(404, "学期不存在");

        int slots = req.getSlotsPerDay() == null ? 12 : req.getSlotsPerDay();
        if (slots < 2 || slots > 12) throw new BizException(400, "slotsPerDay 必须在 2–12 之间");

        int weekEnd = term.getWeekCount() == null ? 16 : term.getWeekCount();
        // 课程按学期归属：只排当前学期的课程，避免跨学期共用课程列表导致重复排课。
        List<Course> courses = courseMapper.selectList(
                Wrappers.<Course>lambdaQuery()
                        .eq(Course::getStatus, "ACTIVE")
                        .eq(Course::getTermId, req.getTermId()));
        List<Classroom> rooms = classroomMapper.selectList(
                Wrappers.<Classroom>lambdaQuery().eq(Classroom::getStatus, "ACTIVE"));
        List<Teacher> teachers = teacherMapper.selectList(
                Wrappers.<Teacher>lambdaQuery().eq(Teacher::getStatus, "ACTIVE"));
        List<ConstraintRule> rules = constraintRuleMapper.selectList(
                Wrappers.<ConstraintRule>lambdaQuery().eq(ConstraintRule::getEnabled, 1));
        List<Schedule> existing = scheduleMapper.selectList(
                Wrappers.<Schedule>lambdaQuery()
                        .eq(Schedule::getTermId, req.getTermId())
                        .eq(Schedule::getStatus, "ACTIVE"));

        // 统计每个课程已落库的节数（节次区间含端点）。二次 generate 时扣除已排学时，
        // 避免给同一课程重复追加排课；已排满的课程直接跳过。
        Map<Long, Integer> scheduledHours = existing.stream().collect(Collectors.groupingBy(
                Schedule::getCourseId,
                Collectors.summingInt(s -> s.getEndSlot() - s.getStartSlot() + 1)));

        Set<Long> activeTeacherIds = teachers.stream().map(Teacher::getId).collect(Collectors.toSet());
        List<CourseInput> courseInputs = new ArrayList<>();
        for (Course c : courses) {
            // R5：教师停课/离职直接不排，而不是等算法层判
            if (!activeTeacherIds.contains(c.getTeacherId())) continue;
            int remaining = c.getWeeklyHours() - scheduledHours.getOrDefault(c.getId(), 0);
            if (remaining <= 0) continue;   // 已排满，跳过，防止重复 confirm 追加
            courseInputs.add(new CourseInput(c.getId(), c.getTeacherId(), c.getStudentCount(),
                    remaining, c.getRoomType(), WeekSpan.of(1, weekEnd)));
        }
        List<RoomInput> roomInputs = rooms.stream()
                .map(r -> new RoomInput(r.getId(), r.getCapacity(), r.getType()))
                .toList();
        List<RuleInput> ruleInputs = parseRules(rules);
        List<Placement> existingPlacements = existing.stream()
                .map(s -> new Placement(s.getCourseId(), s.getTeacherId(), s.getClassroomId(),
                        s.getWeekDay(), s.getStartSlot(), s.getEndSlot(),
                        WeekSpan.of(s.getWeekStart(), s.getWeekEnd())))
                .toList();

        Result result = engine.schedule(courseInputs, roomInputs, ruleInputs, existingPlacements, slots);

        Map<Long, Course> courseMap = courses.stream()
                .collect(Collectors.toMap(Course::getId, Function.identity(), (a, b) -> a));
        Map<Long, Teacher> teacherMap = teachers.stream()
                .collect(Collectors.toMap(Teacher::getId, Function.identity(), (a, b) -> a));
        Map<Long, Classroom> roomMap = rooms.stream()
                .collect(Collectors.toMap(Classroom::getId, Function.identity(), (a, b) -> a));

        SchedulePreviewVO vo = new SchedulePreviewVO();
        String previewId = UUID.randomUUID().toString().replace("-", "");
        vo.setPreviewId(previewId);
        vo.setTermId(req.getTermId());
        vo.setSuccess(result.isSuccess());
        vo.setExhausted(result.isExhausted());
        vo.setBudgetExceeded(result.isBudgetExceeded());
        vo.setNodes(result.getNodes());
        vo.setDraft(result.getDraft().stream()
                .map(p -> toVO(p, req.getTermId(), courseMap, teacherMap, roomMap))
                .toList());
        vo.setUnplaced(result.getUnplaced().stream().map(u -> {
            SchedulePreviewVO.UnplacedVO x = new SchedulePreviewVO.UnplacedVO();
            x.setCourseId(u.getCourseId());
            Course c = courseMap.get(u.getCourseId());
            x.setCourseName(c == null ? null : c.getCourseName());
            x.setLength(u.getLength());
            x.setReasons(u.getReasons());
            return x;
        }).toList());

        PreviewCache.PreviewSnapshot snapshot = new PreviewCache.PreviewSnapshot();
        snapshot.setVo(vo);
        snapshot.setTermId(req.getTermId());
        snapshot.setCreatedAt(System.currentTimeMillis());
        previewCache.put(previewId, snapshot);

        if (!result.getUnplaced().isEmpty()) {
            auditLog("GENERATE_UNPLACED", "TERM", req.getTermId(),
                    "未落位 " + result.getUnplaced().size() + " 个课次");
        }
        return vo;
    }

    /** 确认落库：单事务批量插入；唯一索引兜底并发，异常整体回滚。 */
    @Transactional
    public void confirm(String previewId) {
        PreviewCache.PreviewSnapshot entry = previewCache.get(previewId);
        if (entry == null) throw new BizException(404, "previewId 不存在或已过期");
        if (System.currentTimeMillis() - entry.getCreatedAt() > 30L * 60 * 1000) {
            previewCache.remove(previewId);
            throw new BizException(410, "预览已过期（30 分钟），请重新生成");
        }
        if (entry.isConfirmed()) throw new BizException(409, "该预览已确认，不允许重复确认");

        List<ScheduleVO> draft = entry.getVo().getDraft() == null ? List.of() : entry.getVo().getDraft();
        for (ScheduleVO p : draft) {
            Schedule s = new Schedule();
            s.setTermId(entry.getTermId());
            s.setCourseId(p.getCourseId());
            s.setTeacherId(p.getTeacherId());
            s.setClassroomId(p.getClassroomId());
            s.setWeekDay(p.getWeekDay());
            s.setStartSlot(p.getStartSlot());
            s.setEndSlot(p.getEndSlot());
            s.setWeekStart(p.getWeekStart());
            s.setWeekEnd(p.getWeekEnd());
            s.setStatus("ACTIVE");
            s.setVersion(0);
            // 双保险：预览生成后到确认前，库可能已被他人改动。唯一索引只能拦完全同槽位，
            // 部分重叠 / 周次不同会被漏过，必须用应用层区间检测再查一次。
            ConflictVO conflict = checkConflictInternal(entry.getTermId(), p.getTeacherId(),
                    p.getClassroomId(), p.getWeekDay(), p.getStartSlot(), p.getEndSlot(),
                    p.getWeekStart(), p.getWeekEnd(), null);
            if (conflict.isConflict()) {
                throw new BizException(409, "确认失败：课表已变化（" + conflict.getReason() + "），请重新生成");
            }
            try {
                scheduleMapper.insert(s);
            } catch (DuplicateKeyException e) {
                // RuntimeException 会触发事务回滚，不带病落库
                throw new BizException(409, "并发撞场：确认已回滚，请重新生成课表");
            }
        }
        previewCache.markConfirmed(previewId, entry);
        auditLog("CONFIRM", "TERM", entry.getTermId(), "落库 " + draft.size() + " 条排课");
    }

    /** 手动微调：先走冲突检测，再带 version 做乐观锁更新。 */
    @Transactional
    public void update(Long id, ScheduleUpdateRequest req) {
        Schedule old = scheduleMapper.selectById(id);
        if (old == null) throw new BizException(404, "排课不存在");
        if (!"ACTIVE".equals(old.getStatus())) throw new BizException(409, "已取消的排课不能微调");

        // 分字段缺省时回退到原值：DTO 的 @NotNull 只在 Controller @Valid 生效，
        // 内部调用/绕过校验时 Integer 拆箱会 NPE。这里用数据库原值兜底，改成"局部更新"语义。
        Long teacherId = req.getTeacherId() == null ? old.getTeacherId() : req.getTeacherId();
        Long roomId = req.getClassroomId() == null ? old.getClassroomId() : req.getClassroomId();
        int day = req.getWeekDay() == null ? old.getWeekDay() : req.getWeekDay();
        int start = req.getStartSlot() == null ? old.getStartSlot() : req.getStartSlot();
        int end = req.getEndSlot() == null ? old.getEndSlot() : req.getEndSlot();
        int weekStart = req.getWeekStart() == null ? old.getWeekStart() : req.getWeekStart();
        int weekEnd = req.getWeekEnd() == null ? old.getWeekEnd() : req.getWeekEnd();
        int version = req.getVersion() == null ? old.getVersion() : req.getVersion();
        ConflictVO conflict = checkConflictInternal(old.getTermId(), teacherId, roomId,
                day, start, end, weekStart, weekEnd, id);
        if (conflict.isConflict()) {
            throw new BizException(409, "微调后冲突：" + conflict.getReason());
        }

        LambdaUpdateWrapper<Schedule> uw = Wrappers.<Schedule>lambdaUpdate()
                .eq(Schedule::getId, id)
                .eq(Schedule::getVersion, version)
                .set(Schedule::getTeacherId, teacherId)
                .set(Schedule::getClassroomId, roomId)
                .set(Schedule::getWeekDay, day)
                .set(Schedule::getStartSlot, start)
                .set(Schedule::getEndSlot, end)
                .set(Schedule::getWeekStart, weekStart)
                .set(Schedule::getWeekEnd, weekEnd)
                .set(Schedule::getVersion, version + 1);
        int rows = scheduleMapper.update(null, uw);
        if (rows == 0) throw new BizException(409, "乐观锁冲突：该排课已被他人修改，请刷新后重试");

        auditLog("UPDATE", "SCHEDULE", id, "version " + version + " → " + (version + 1));
    }

    /**
     * 取消排课：物理删除以释放唯一索引槽位，操作痕迹留在 audit_log。
     * 不能做软删除——唯一索引不含 status，CANCELLED 行仍会占住时段导致重排无法落库。
     */
    @Transactional
    public void cancel(Long id) {
        Schedule old = scheduleMapper.selectById(id);
        if (old == null) throw new BizException(404, "排课不存在");
        int rows = scheduleMapper.delete(Wrappers.<Schedule>lambdaQuery()
                .eq(Schedule::getId, id)
                .eq(Schedule::getVersion, old.getVersion()));
        if (rows == 0) throw new BizException(409, "乐观锁冲突：该排课已被他人修改");
        auditLog("CANCEL", "SCHEDULE", id, "删除排课，原 version=" + old.getVersion());
    }

    /** 冲突预检：区间条件与定稿一致，能拦住字符串唯一索引拦不住的部分重叠。 */
    public ConflictVO checkConflict(ConflictCheckRequest req) {
        return checkConflictInternal(req.getTermId(), req.getTeacherId(), req.getClassroomId(),
                req.getWeekDay(), req.getStartSlot(), req.getEndSlot(),
                req.getWeekStart(), req.getWeekEnd(), req.getExcludeScheduleId());
    }

    private ConflictVO checkConflictInternal(Long termId, Long teacherId, Long roomId,
                                             int day, int start, int end, int weekStart, int weekEnd,
                                             Long excludeId) {
        if (start > end || weekStart > weekEnd) {
            throw new BizException(400, "节次或周次区间非法");
        }
        LambdaQueryWrapper<Schedule> qw = Wrappers.<Schedule>lambdaQuery()
                .eq(Schedule::getTermId, termId)
                .eq(Schedule::getWeekDay, day)
                // 节次区间含两端：已有 1-2 与新 2-3 在第 2 节相交，必须判冲突。
                // 架构定稿写的是严格不等号，与算法文档 2.2 的含端点语义矛盾，这里按算法语义修正。
                .le(Schedule::getStartSlot, end)            // 已有.start <= 新.end
                .ge(Schedule::getEndSlot, start)            // 已有.end >= 新.start
                .le(Schedule::getWeekStart, weekEnd)         // 已有.weekStart <= 新.weekEnd
                .ge(Schedule::getWeekEnd, weekStart)         // 已有.weekEnd >= 新.weekStart
                .ne(Schedule::getStatus, "CANCELLED")
                .and(w -> w.eq(Schedule::getTeacherId, teacherId)
                           .or().eq(Schedule::getClassroomId, roomId));
        if (excludeId != null) qw.ne(Schedule::getId, excludeId);
        List<Schedule> hits = scheduleMapper.selectList(qw);
        if (hits.isEmpty()) return ConflictVO.ok();
        Schedule hit = hits.get(0);
        String reason = hit.getTeacherId().equals(teacherId) ? "教师时间冲突" : "教室时间冲突";
        return ConflictVO.conflict(reason, hit.getId());
    }

    public List<ScheduleVO> query(Long termId, Integer weekDay, Long teacherId, Long classroomId) {
        LambdaQueryWrapper<Schedule> qw = Wrappers.<Schedule>lambdaQuery()
                .eq(Schedule::getStatus, "ACTIVE");
        if (termId != null) qw.eq(Schedule::getTermId, termId);
        if (weekDay != null) qw.eq(Schedule::getWeekDay, weekDay);
        if (teacherId != null) qw.eq(Schedule::getTeacherId, teacherId);
        if (classroomId != null) qw.eq(Schedule::getClassroomId, classroomId);
        qw.orderByAsc(Schedule::getWeekDay).orderByAsc(Schedule::getStartSlot);
        return scheduleMapper.selectList(qw).stream().map(this::toVO).toList();
    }

    public ScheduleVO getById(Long id) {
        Schedule s = scheduleMapper.selectById(id);
        if (s == null) throw new BizException(404, "排课不存在");
        return toVO(s);
    }

    private List<RuleInput> parseRules(List<ConstraintRule> rules) {
        List<RuleInput> out = new ArrayList<>();
        for (ConstraintRule r : rules) {
            try {
                Map<?, ?> json = objectMapper.readValue(r.getRuleJson(), Map.class);
                Object rawDays = json.get("weekDays");
                if (!(rawDays instanceof List<?> list)) continue;
                Set<Integer> days = list.stream()
                        .map(v -> ((Number) v).intValue())
                        .collect(Collectors.toSet());
                out.add(new RuleInput(r.getRuleType(), r.getTargetType(), r.getTargetId(), days));
            } catch (IOException | ClassCastException e) {
                throw new BizException(400, "约束规则 rule_json 格式错误: id=" + r.getId());
            }
        }
        return out;
    }

    private ScheduleVO toVO(Placement p, Long termId, Map<Long, Course> courses,
                            Map<Long, Teacher> teachers, Map<Long, Classroom> rooms) {
        ScheduleVO v = new ScheduleVO();
        v.setTermId(termId);
        v.setCourseId(p.getCourseId());
        Course c = courses.get(p.getCourseId());
        v.setCourseName(c == null ? null : c.getCourseName());
        v.setTeacherId(p.getTeacherId());
        Teacher t = teachers.get(p.getTeacherId());
        v.setTeacherName(t == null ? null : t.getName());
        v.setClassroomId(p.getRoomId());
        Classroom r = rooms.get(p.getRoomId());
        v.setRoomNo(r == null ? null : r.getRoomNo());
        v.setWeekDay(p.getWeekDay());
        v.setStartSlot(p.getStartSlot());
        v.setEndSlot(p.getEndSlot());
        v.setWeekStart(p.getWeeks().firstWeek());
        v.setWeekEnd(p.getWeeks().lastWeek());
        v.setStatus("DRAFT");
        return v;
    }

    private ScheduleVO toVO(Schedule s) {
        ScheduleVO v = new ScheduleVO();
        v.setId(s.getId());
        v.setTermId(s.getTermId());
        v.setCourseId(s.getCourseId());
        Course c = courseMapper.selectById(s.getCourseId());
        v.setCourseName(c == null ? null : c.getCourseName());
        v.setTeacherId(s.getTeacherId());
        Teacher t = teacherMapper.selectById(s.getTeacherId());
        v.setTeacherName(t == null ? null : t.getName());
        v.setClassroomId(s.getClassroomId());
        Classroom r = classroomMapper.selectById(s.getClassroomId());
        v.setRoomNo(r == null ? null : r.getRoomNo());
        v.setWeekDay(s.getWeekDay());
        v.setStartSlot(s.getStartSlot());
        v.setEndSlot(s.getEndSlot());
        v.setWeekStart(s.getWeekStart());
        v.setWeekEnd(s.getWeekEnd());
        v.setStatus(s.getStatus());
        v.setVersion(s.getVersion());
        return v;
    }

    private void auditLog(String operation, String targetType, Long targetId, String detail) {
        AuditLog log = new AuditLog();
        log.setOperation(operation);
        log.setTargetType(targetType);
        log.setTargetId(targetId);
        log.setDetailJson(detail);
        auditLogPublisher.publish(log);
    }
}
