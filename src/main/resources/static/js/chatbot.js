/* ═══════════════════════════════════════════════════════════════════════
   SmartPortal Chatbot Widget — Interactive Chat UI
   ═══════════════════════════════════════════════════════════════════════ */
(function () {
    'use strict';

    // ── Build the widget HTML ───────────────────────────────────────────
    const widgetHTML = `
    <button id="chatbot-toggle" title="Chat with us">
        💬
        <span class="badge-dot"></span>
    </button>
    <div id="chatbot-panel">
        <div id="chatbot-header">
            <div class="avatar">🤖</div>
            <div class="header-info">
                <h4>SmartPortal Assistant</h4>
                <span>● Online — Ask me anything</span>
            </div>
            <button class="close-btn" id="chatbot-close" title="Close chat">✕</button>
        </div>
        <div id="chatbot-messages"></div>
        <div id="chatbot-input-area">
            <input type="text" id="chatbot-input" placeholder="Type your question..." autocomplete="off" />
            <button id="chatbot-send" title="Send">➤</button>
        </div>
    </div>`;

    // Inject into page
    const container = document.createElement('div');
    container.id = 'chatbot-widget';
    container.innerHTML = widgetHTML;
    document.body.appendChild(container);

    // ── Elements ────────────────────────────────────────────────────────
    const toggleBtn  = document.getElementById('chatbot-toggle');
    const panel      = document.getElementById('chatbot-panel');
    const closeBtn   = document.getElementById('chatbot-close');
    const messagesEl = document.getElementById('chatbot-messages');
    const inputEl    = document.getElementById('chatbot-input');
    const sendBtn    = document.getElementById('chatbot-send');

    let isOpen = false;
    let isWaiting = false;

    // ── Toggle Panel ────────────────────────────────────────────────────
    toggleBtn.addEventListener('click', () => {
        isOpen = !isOpen;
        if (isOpen) {
            panel.classList.add('open');
            toggleBtn.innerHTML = '✕';
            inputEl.focus();
            // Show welcome message on first open
            if (messagesEl.children.length === 0) {
                showWelcome();
            }
        } else {
            closePanel();
        }
    });

    closeBtn.addEventListener('click', () => {
        closePanel();
    });

    function closePanel() {
        isOpen = false;
        panel.classList.remove('open');
        toggleBtn.innerHTML = '💬<span class="badge-dot"></span>';
    }

    // ── Send Message ────────────────────────────────────────────────────
    sendBtn.addEventListener('click', sendMessage);
    inputEl.addEventListener('keydown', (e) => {
        if (e.key === 'Enter' && !e.shiftKey) {
            e.preventDefault();
            sendMessage();
        }
    });

    function sendMessage() {
        const text = inputEl.value.trim();
        if (!text || isWaiting) return;

        addMessage(text, 'user');
        inputEl.value = '';
        inputEl.focus();

        showTyping();
        isWaiting = true;

        fetch('/api/chatbot', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ message: text })
        })
        .then(res => {
            if (!res.ok) throw new Error('Server error');
            return res.json();
        })
        .then(data => {
            removeTyping();
            addMessage(formatMarkdown(data.reply), 'bot');
            if (data.suggestions && data.suggestions.length > 0) {
                addSuggestions(data.suggestions);
            }
        })
        .catch(() => {
            removeTyping();
            addMessage('Sorry, something went wrong. Please try again. 🔄', 'bot');
        })
        .finally(() => {
            isWaiting = false;
        });
    }

    // ── Suggestion Click ────────────────────────────────────────────────
    function sendSuggestion(text) {
        inputEl.value = text;
        sendMessage();
    }

    // ── Add Message Bubble ──────────────────────────────────────────────
    function addMessage(content, sender) {
        const div = document.createElement('div');
        div.className = 'chat-msg ' + sender;
        div.innerHTML = content;
        messagesEl.appendChild(div);
        scrollToBottom();
    }

    // ── Add Suggestion Buttons ──────────────────────────────────────────
    function addSuggestions(suggestions) {
        const wrapper = document.createElement('div');
        wrapper.className = 'chat-suggestions';
        suggestions.forEach(text => {
            const btn = document.createElement('button');
            btn.textContent = text;
            btn.addEventListener('click', () => {
                // Remove this suggestion row
                wrapper.remove();
                sendSuggestion(text);
            });
            wrapper.appendChild(btn);
        });
        messagesEl.appendChild(wrapper);
        scrollToBottom();
    }

    // ── Typing Indicator ────────────────────────────────────────────────
    function showTyping() {
        const div = document.createElement('div');
        div.className = 'typing-indicator';
        div.id = 'chatbot-typing';
        div.innerHTML = '<span></span><span></span><span></span>';
        messagesEl.appendChild(div);
        scrollToBottom();
    }

    function removeTyping() {
        const el = document.getElementById('chatbot-typing');
        if (el) el.remove();
    }

    // ── Welcome Message ─────────────────────────────────────────────────
    function showWelcome() {
        const welcome = "Hello! 👋 I'm the <strong>SmartPortal Assistant</strong>.<br><br>" +
            "I can help you with:<br>" +
            "• Auctions & Bidding<br>" +
            "• Tenders & Proposals<br>" +
            "• Account & Login<br>" +
            "• Platform Navigation<br><br>" +
            "What would you like to know?";
        addMessage(welcome, 'bot');
        addSuggestions([
            "How do I sign up?",
            "How to bid on an auction?",
            "How to fill a tender?",
            "What are the user roles?"
        ]);
    }

    // ── Markdown-ish Formatting ─────────────────────────────────────────
    function formatMarkdown(text) {
        return text
            .replace(/\*\*(.*?)\*\*/g, '<strong>$1</strong>')    // **bold**
            .replace(/_(.*?)_/g, '<em>$1</em>')                  // _italic_
            .replace(/\n/g, '<br>');                               // newlines
    }

    // ── Auto-scroll ─────────────────────────────────────────────────────
    function scrollToBottom() {
        requestAnimationFrame(() => {
            messagesEl.scrollTop = messagesEl.scrollHeight;
        });
    }

})();
