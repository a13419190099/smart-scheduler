package com.guanlan.scheduler.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 课程。roomType 是 R4 教室类型严格匹配的依据。 */
@Data
@TableName("course")
public class Course {
    private Long id;
    /** 所属学期：课程按学期归属，避免跨学期混排。 */
    private Long termId;
    private String courseCode;
    private String courseName;
    private Long teacherId;
    private Integer credit;
    private Integer weeklyHours;
    private Integer studentCount;
    private String roomType;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
