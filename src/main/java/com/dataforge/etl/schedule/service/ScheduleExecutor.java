package com.dataforge.etl.schedule.service;

import com.dataforge.etl.common.enums.TriggerType;
import com.dataforge.etl.common.exception.BizException;
import com.dataforge.etl.engine.PipelineEngine;
import com.dataforge.etl.schedule.entity.ScheduleJob;
import com.dataforge.etl.schedule.repository.ScheduleJobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 调度执行器:每秒扫描一次启用中的调度任务,
 * 到达 nextFireAt 即以 SCHEDULED 方式触发管道,并滚动更新 lastFireAt / nextFireAt。
 */
@Component
public class ScheduleExecutor {

    private static final Logger log = LoggerFactory.getLogger(ScheduleExecutor.class);

    private final ScheduleJobRepository scheduleRepository;
    private final CronParser cronParser;
    private final PipelineEngine pipelineEngine;
    private final TransactionOperations transactions;

    public ScheduleExecutor(ScheduleJobRepository scheduleRepository,
                            CronParser cronParser,
                            PipelineEngine pipelineEngine) {
        this(scheduleRepository, cronParser, pipelineEngine, TransactionOperations.withoutTransaction());
    }

    @Autowired
    ScheduleExecutor(ScheduleJobRepository scheduleRepository, CronParser cronParser,
                     PipelineEngine pipelineEngine, TransactionOperations transactions) {
        this.scheduleRepository = scheduleRepository;
        this.cronParser = cronParser;
        this.pipelineEngine = pipelineEngine;
        this.transactions = transactions;
    }

    /** 每秒扫描(启动 20 秒后开始,避开种子初始化窗口) */
    @Scheduled(fixedDelay = 1000, initialDelay = 20000)
    public void scan() {
        List<ScheduleJob> jobs;
        try {
            jobs = scheduleRepository.findByEnabledTrue();
        } catch (Exception e) {
            log.error("调度扫描读取任务失败: {}", e.getClass().getSimpleName());
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (ScheduleJob job : jobs) {
            if (job.getNextFireAt() != null && job.getNextFireAt().isAfter(now)) {
                continue;
            }
            try {
                // 每个任务独立提交运行记录和触发时间，避免单条写入失败回滚整批。
                transactions.executeWithoutResult(status -> scheduleRepository.findById(job.getId())
                        .filter(current -> Boolean.TRUE.equals(current.getEnabled()))
                        .ifPresent(current -> process(current, now)));
            } catch (Exception e) {
                log.error("调度任务处理失败: jobId={}, pipelineId={}, type={}",
                        job.getId(), job.getPipelineId(), e.getClass().getSimpleName());
            }
        }
    }

    private void process(ScheduleJob job, LocalDateTime now) {
        LocalDateTime due = job.getNextFireAt();
        if (due != null && due.isAfter(now)) {
            return;
        }
        try {
            job.setNextFireAt(cronParser.nextFireTime(job.getCronExpression(), now));
        } catch (BizException invalidCron) {
            job.setEnabled(false);
            scheduleRepository.save(job);
            log.warn("调度表达式无效，停用任务: jobId={}, pipelineId={}", job.getId(), job.getPipelineId());
            return;
        }
        // 未设置首次触发时间时仅补算。停用或已删除的管道跳过本次，仍按计划滚动。
        if (due != null) {
            try {
                pipelineEngine.trigger(job.getPipelineId(), TriggerType.SCHEDULED);
                job.setLastFireAt(now);
            } catch (BizException unavailable) {
                log.warn("管道不可用，跳过本次调度: jobId={}, pipelineId={}, code={}",
                        job.getId(), job.getPipelineId(), unavailable.getCode());
            }
        }
        scheduleRepository.save(job);
    }
}
