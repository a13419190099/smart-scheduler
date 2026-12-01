package com.guanlan.scheduler.service;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.guanlan.scheduler.entity.Course;
import com.guanlan.scheduler.mapper.CourseMapper;
import org.springframework.stereotype.Service;

@Service
public class CourseService extends ServiceImpl<CourseMapper, Course> {
}
