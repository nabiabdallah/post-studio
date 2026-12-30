package io.github.nabiabdallah.poststudio.application.port.in;

import io.github.nabiabdallah.poststudio.domain.Post;

public interface SchedulePostUseCase {

    Post schedule(SchedulePostCommand command);
}
