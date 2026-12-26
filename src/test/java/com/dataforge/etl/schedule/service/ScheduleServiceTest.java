package com.dataforge.etl.schedule.service;

import com.dataforge.etl.common.exception.BizException;
import com.dataforge.etl.pipeline.entity.Pipeline;
import com.dataforge.etl.pipeline.repository.PipelineRepository;
import com.dataforge.etl.schedule.entity.ScheduleJob;
import com.dataforge.etl.schedule.repository.ScheduleJobRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScheduleServiceTest {

    @Test
    void 非法调度不写库且后续合法任务仍可保存() {
        PipelineRepository pipelines = mock(PipelineRepository.class);
        ScheduleJobRepository schedules = mock(ScheduleJobRepository.class);
        when(pipelines.findById(1L)).thenReturn(Optional.of(new Pipeline()));
        ScheduleService service = new ScheduleService(schedules, pipelines, new CronParser());

        ScheduleJob invalid = new ScheduleJob();
        invalid.setPipelineId(1L);
        invalid.setCronExpression("1,60/5 * * * * *");
        assertThrows(BizException.class, () -> service.create(invalid));
        verifyNoInteractions(schedules);

        ScheduleJob valid = new ScheduleJob();
        valid.setPipelineId(1L);
        valid.setCronExpression("0 0 9-18/3 * * *");
        service.create(valid);
        verify(schedules).save(valid);
        assertNotNull(valid.getNextFireAt());
        assertEquals(0, valid.getNextFireAt().getMinute());
        assertEquals(0, valid.getNextFireAt().getSecond());
    }
}
