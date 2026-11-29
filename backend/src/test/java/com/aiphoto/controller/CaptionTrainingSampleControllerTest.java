package com.aiphoto.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.aiphoto.entity.CaptionTrainingSample;
import com.aiphoto.entity.Photo;
import com.aiphoto.entity.User;
import com.aiphoto.repository.CaptionTrainingSampleRepository;
import com.aiphoto.repository.PhotoRepository;
import com.aiphoto.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

class CaptionTrainingSampleControllerTest {
    @Test
    void savesSampleForCurrentUserAndRejectsOtherUsersSample() {
        var samples = mock(CaptionTrainingSampleRepository.class);
        var photos = mock(PhotoRepository.class);
        var users = mock(UserRepository.class);
        var auth = mock(Authentication.class);
        var user = new User();
        user.setId(7L);
        when(auth.getName()).thenReturn("alice");
        when(users.findByUsername("alice")).thenReturn(Optional.of(user));
        when(photos.findById(3L)).thenReturn(Optional.of(new Photo()));
        when(samples.save(any())).thenAnswer(call -> call.getArgument(0));
        var controller = new CaptionTrainingSampleController(samples, photos, users);
        var request = new CaptionTrainingSampleController.Request("描述衣着", "白衣服", "白色连衣裙", "Qwen", "CONFIRMED");

        CaptionTrainingSample saved = controller.create(3L, auth, request);
        assertEquals(7L, saved.getUserId());
        assertEquals(3L, saved.getPhotoId());
        assertEquals("白色连衣裙", saved.getCorrectedAnswer());
        assertThrows(ResponseStatusException.class, () -> controller.update(3L, 10L, auth, request));
        verify(samples).findByIdAndUserIdAndPhotoId(10L, 7L, 3L);
    }
}
