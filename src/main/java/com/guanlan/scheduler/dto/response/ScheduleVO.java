package com.guanlan.scheduler.dto.response;

import lombok.Data;

/** 课表条目视图：把 ID 翻成名称，前端不用再查三次字典。 */
@Data
public class ScheduleVO {
    private Long id;
    private Long termId;
    private Long courseId;
    private String courseName;
    private Long teacherId;
    private String teacherName;
    private Long classroomId;
    private String roomNo;
    private Integer weekDay;
    private Integer startSlot;
    private Integer endSlot;
    private Integer weekStart;
    private Integer weekEnd;
    private String status;
    private Integer version;
}
