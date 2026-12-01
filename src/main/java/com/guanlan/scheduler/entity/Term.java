package com.guanlan.scheduler.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDate;

/** 学期。排课必须带 termId，不同学期课表互不干扰。 */
@Data
@TableName("term")
public class Term {
    private Long id;
    private String name;
    private LocalDate startDate;
    private LocalDate endDate;
    private Integer weekCount;
    private String status;
}
