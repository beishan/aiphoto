package com.aiphoto.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

@Data
@Entity
@Table(name = "caption_training_samples")
public class CaptionTrainingSample {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private Long userId;
    @Column(nullable = false)
    private Long photoId;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String instruction;
    @Column(columnDefinition = "TEXT")
    private String originalAnswer;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String correctedAnswer;
    @Column(length = 120)
    private String modelName;
    @Column(nullable = false, length = 20)
    private String status;
    @CreationTimestamp
    private LocalDateTime createdAt;
    @UpdateTimestamp
    private LocalDateTime updatedAt;
}
