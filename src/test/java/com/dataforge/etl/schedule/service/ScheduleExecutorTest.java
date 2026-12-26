package com.dataforge.etl.schedule.service;

import com.dataforge.etl.common.enums.TriggerType;
import com.dataforge.etl.engine.PipelineEngine;
import com.dataforge.etl.engine.RunEventPublisher;
import com.dataforge.etl.pipeline.entity.Pipeline;
import com.dataforge.etl.pipeline.repository.PipelineRepository;
import com.dataforge.etl.run.entity.PipelineRun;
import com.dataforge.etl.run.entity.RunLog;
import com.dataforge.etl.run.repository.PipelineRunRepository;
import com.dataforge.etl.run.repository.RunLogRepository;
import com.dataforge.etl.run.service.RunService;
import com.dataforge.etl.schedule.entity.ScheduleJob;
import com.dataforge.etl.schedule.repository.ScheduleJobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScheduleExecutorTest {
    private final TransactionTemplate transactions = new TransactionTemplate(
            new DataSourceTransactionManager(new DriverManagerDataSource("jdbc:h2:mem:")));
    private final ScheduleJobRepository jobs = mock(ScheduleJobRepository.class);
    private final PipelineRepository pipelines = mock(PipelineRepository.class);
    private final PipelineRunRepository runs = mock(PipelineRunRepository.class);
    private final RunLogRepository logs = mock(RunLogRepository.class);
    private final ThreadPoolTaskExecutor workers = mock(ThreadPoolTaskExecutor.class);
    private final RunEventPublisher events = mock(RunEventPublisher.class);
    private final PipelineEngine engine = new PipelineEngine(pipelines, null, null, runs, null, logs,
            null, null, null, mock(RunService.class), events, null, workers, null, List.of());
    private final ScheduleExecutor scheduler = new ScheduleExecutor(jobs, new CronParser(), engine, transactions);

    @BeforeEach
    void prepare() {
        Pipeline pipeline = new Pipeline();
        pipeline.setId(1L);
        when(pipelines.findById(1L)).thenReturn(Optional.of(pipeline));
        when(runs.save(any(PipelineRun.class))).thenAnswer(call -> {
            PipelineRun run = call.getArgument(0);
            run.setId(42L);
            return run;
        });
    }

    @Test
    void 提交后才广播和执行() {
        transactions.executeWithoutResult(status -> {
            assertEquals(42L, engine.trigger(1L, TriggerType.SCHEDULED));
            verifyNoInteractions(workers, events);
        });
        var order = inOrder(events, workers);
        order.verify(events).publish(eq("RUN_UPDATE"), any());
        order.verify(workers).submit(any(Runnable.class));
    }

    @Test
    void 手动触发无需等待外层事务() {
        assertEquals(42L, engine.trigger(1L, TriggerType.MANUAL));
        verify(workers).submit(any(Runnable.class));
    }

    @Test
    void 日志主键冲突仅重试插入且仅广播一次() {
        PipelineRun pending = new PipelineRun();
        pending.setId(42L);
        when(runs.findById(42L)).thenReturn(Optional.of(pending));
        when(logs.save(any(RunLog.class)))
                .thenThrow(new DataIntegrityViolationException("主键冲突", new SQLException("duplicate", "23505")))
                .thenAnswer(call -> call.getArgument(0));
        engine.requestCancel(42L);
        verify(logs, times(2)).save(any(RunLog.class));
        verify(events).publish(eq("LOG"), any(RunLog.class));
        verifyNoInteractions(workers);
    }

    @Test
    void 首个任务保存失败时不派发且后续任务正常提交() {
        ScheduleJob first = due(1L);
        ScheduleJob second = due(2L);
        when(jobs.findByEnabledTrue()).thenReturn(List.of(first, second));
        when(jobs.save(first)).thenThrow(new IllegalStateException());
        scheduler.scan();
        verify(jobs).save(second);
        assertNotNull(second.getLastFireAt());
        verify(runs, times(2)).save(any(PipelineRun.class));
        verify(workers).submit(any(Runnable.class));
        verify(events).publish(eq("RUN_UPDATE"), any());
    }

    @Test
    void 非法表达式只停用当前任务且不提前派发() {
        ScheduleJob invalid = due(1L);
        invalid.setCronExpression("60/5 * * * * *");
        ScheduleJob uninitialized = due(2L);
        uninitialized.setNextFireAt(null);
        when(jobs.findByEnabledTrue()).thenReturn(List.of(invalid, uninitialized));
        scheduler.scan();
        assertFalse(invalid.getEnabled());
        assertNotNull(uninitialized.getNextFireAt());
        verifyNoInteractions(runs, workers, events);
    }

    private ScheduleJob due(long id) {
        ScheduleJob job = new ScheduleJob();
        job.setId(id);
        job.setPipelineId(1L);
        job.setCronExpression("0 * * * * *");
        job.setNextFireAt(LocalDateTime.now().minusMinutes(1));
        when(jobs.findById(id)).thenReturn(Optional.of(job));
        return job;
    }
}
