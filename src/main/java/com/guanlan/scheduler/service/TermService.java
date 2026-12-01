package com.guanlan.scheduler.service;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.guanlan.scheduler.entity.Term;
import com.guanlan.scheduler.mapper.TermMapper;
import org.springframework.stereotype.Service;

@Service
public class TermService extends ServiceImpl<TermMapper, Term> {
}
