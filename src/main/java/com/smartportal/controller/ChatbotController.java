package com.smartportal.controller;

import com.smartportal.dto.ChatRequest;
import com.smartportal.dto.ChatResponse;
import com.smartportal.service.ChatbotService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/chatbot")
public class ChatbotController {

    private final ChatbotService chatbotService;

    public ChatbotController(ChatbotService chatbotService) {
        this.chatbotService = chatbotService;
    }

    @PostMapping
    public ResponseEntity<ChatResponse> chat(@RequestBody ChatRequest request) {
        ChatResponse response = chatbotService.getResponse(request.getMessage());
        return ResponseEntity.ok(response);
    }
}
