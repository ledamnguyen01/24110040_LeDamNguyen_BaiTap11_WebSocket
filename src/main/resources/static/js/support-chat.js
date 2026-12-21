(function () {
    'use strict';

    var STORAGE_KEY = 'support_chat_session_v1';
    var stompClient = null;
    var currentSession = null;
    var currentConversation = null;
    var renderedMessageIds = new Set();
    var hasConnectedOnce = false;
    var typingTimeout = null;
    var isCurrentlyTyping = false;
    var remoteTypingClearTimer = null;

    var startSection = document.getElementById('startSection');
    var chatSection = document.getElementById('chatSection');
    var startChatForm = document.getElementById('startChatForm');
    var startAlert = document.getElementById('startAlert');
    var btnStartChat = document.getElementById('btnStartChat');

    var roomCodeTitle = document.getElementById('roomCodeTitle');
    var roomStatusBadge = document.getElementById('roomStatusBadge');
    var roomSubInfo = document.getElementById('roomSubInfo');
    var customerMessages = document.getElementById('customerMessages');
    var customerTypingBar = document.getElementById('customerTypingBar');
    var customerSendForm = document.getElementById('customerSendForm');
    var customerMessageInput = document.getElementById('customerMessageInput');
    var customerClosedBanner = document.getElementById('customerClosedBanner');
    var customerChatAlert = document.getElementById('customerChatAlert');
    var customerWsDot = document.getElementById('customerWsDot');
    var customerWsLabel = document.getElementById('customerWsLabel');

    function escapeHtml(str) {
        return String(str == null ? '' : str)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    function formatTime(iso) {
        if (!iso) return '';
        var d = new Date(iso);
        if (isNaN(d.getTime())) return '';
        return d.toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' });
    }

    function statusMeta(status) {
        if (status === 'ACTIVE') {
            return { text: 'Đang hỗ trợ', cls: 'badge-active' };
        }
        if (status === 'CLOSED') {
            return { text: 'Đã đóng', cls: 'badge-closed' };
        }
        return { text: 'Đang chờ nhân viên', cls: 'badge-waiting' };
    }

    function setWsIndicator(state, label) {
        customerWsDot.className = 'ws-dot ' + state;
        customerWsLabel.textContent = label;
    }

    function showError(el, msg) {
        el.textContent = msg;
        el.classList.remove('hidden');
    }

    function hideError(el) {
        el.textContent = '';
        el.classList.add('hidden');
    }

    function saveSession(session) {
        currentSession = session;
        localStorage.setItem(STORAGE_KEY, JSON.stringify(session));
    }

    function clearSession() {
        currentSession = null;
        currentConversation = null;
        renderedMessageIds.clear();
        hasConnectedOnce = false;
        localStorage.removeItem(STORAGE_KEY);
        disconnectWebSocket();
        customerMessages.innerHTML = '';
        customerTypingBar.textContent = '';
        chatSection.classList.add('hidden');
        startSection.classList.remove('hidden');
        setWsIndicator('', 'Chưa kết nối');
    }

    function updateConversationHeader(conv) {
        currentConversation = conv;
        roomCodeTitle.textContent = conv.roomCode;
        var meta = statusMeta(conv.status);
        roomStatusBadge.className = 'badge ' + meta.cls;
        roomStatusBadge.textContent = meta.text;

        var agentText = conv.assignedAgentName
            ? ' · Nhân viên phụ trách: ' + conv.assignedAgentName
            : ' · Chưa phân công nhân viên';
        roomSubInfo.textContent = 'Chủ đề: ' + conv.topic + ' · ' + conv.customerName + ' (' + conv.customerEmail + ')' + agentText;

        var isClosed = conv.status === 'CLOSED';
        customerSendForm.classList.toggle('hidden', isClosed);
        customerClosedBanner.classList.toggle('hidden', !isClosed);
        if (isClosed) {
            customerTypingBar.textContent = '';
        }
    }

    function appendMessage(msg) {
        if (msg.id && renderedMessageIds.has(msg.id)) {
            return;
        }
        if (msg.id) {
            renderedMessageIds.add(msg.id);
        }

        var row = document.createElement('div');
        if (msg.senderType === 'SYSTEM') {
            row.className = 'msg-row system';
            row.innerHTML = '<div class="msg-system-pill">' + escapeHtml(msg.content) + '</div>';
        } else {
            var isMine = msg.senderType === 'CUSTOMER';
            row.className = 'msg-row ' + (isMine ? 'mine' : 'theirs');
            row.innerHTML =
                '<div class="msg-meta">' + escapeHtml(msg.senderName) + ' · ' + escapeHtml(formatTime(msg.createdAt)) + '</div>' +
                '<div class="msg-bubble">' + escapeHtml(msg.content) + '</div>';
        }

        customerMessages.appendChild(row);
        customerMessages.scrollTop = customerMessages.scrollHeight;
    }

    function disconnectWebSocket() {
        if (stompClient) {
            try {
                stompClient.deactivate();
            } catch (ignored) {
            }
            stompClient = null;
        }
    }

    function resyncCurrentRoom(session) {
        var headers = { 'X-Customer-Token': session.customerToken };
        Promise.all([
            fetch('/api/support/conversations/' + encodeURIComponent(session.roomCode), { headers: headers }),
            fetch('/api/support/conversations/' + encodeURIComponent(session.roomCode) + '/messages', { headers: headers })
        ]).then(function (responses) {
            if (!responses[0].ok || !responses[1].ok) {
                return null;
            }
            return Promise.all([responses[0].json(), responses[1].json()]);
        }).then(function (results) {
            if (!results || !currentSession || currentSession.roomCode !== session.roomCode) return;
            updateConversationHeader(results[0]);
            results[1].forEach(appendMessage);
        }).catch(function () {
            // Keep existing messages on transient error
        });
    }

    function connectWebSocket(session) {
        disconnectWebSocket();
        hasConnectedOnce = false;
        setWsIndicator('connecting', 'Đang kết nối WebSocket...');

        stompClient = new StompJs.Client({
            webSocketFactory: function () {
                return new SockJS('/ws');
            },
            connectHeaders: {
                'X-Room-Code': session.roomCode,
                'X-Customer-Token': session.customerToken
            },
            reconnectDelay: 4000,
            heartbeatIncoming: 10000,
            heartbeatOutgoing: 10000
        });

        stompClient.onConnect = function () {
            var isReconnect = hasConnectedOnce;
            hasConnectedOnce = true;
            setWsIndicator('online', 'Đã kết nối Realtime');
            hideError(customerChatAlert);

            if (isReconnect) {
                resyncCurrentRoom(session);
            }

            stompClient.subscribe('/topic/conversations/' + session.roomCode, function (frame) {
                var msg = JSON.parse(frame.body);
                appendMessage(msg);
                if (currentConversation) {
                    var changed = false;
                    if (msg.conversationStatus && msg.conversationStatus !== currentConversation.status) {
                        currentConversation.status = msg.conversationStatus;
                        changed = true;
                    }
                    if (msg.assignedAgentName && msg.assignedAgentName !== currentConversation.assignedAgentName) {
                        currentConversation.assignedAgentName = msg.assignedAgentName;
                        changed = true;
                    }
                    if (changed) {
                        updateConversationHeader(currentConversation);
                    }
                }
            });

            stompClient.subscribe('/topic/conversations/' + session.roomCode + '/typing', function (frame) {
                var ev = JSON.parse(frame.body);
                if (ev.senderType === 'AGENT') {
                    if (remoteTypingClearTimer) {
                        clearTimeout(remoteTypingClearTimer);
                    }
                    if (ev.typing) {
                        customerTypingBar.textContent = (ev.senderName || 'Nhân viên CSKH') + ' đang nhập...';
                        remoteTypingClearTimer = setTimeout(function () {
                            customerTypingBar.textContent = '';
                        }, 3000);
                    } else {
                        customerTypingBar.textContent = '';
                    }
                }
            });
        };

        stompClient.onWebSocketClose = function () {
            if (currentSession) {
                setWsIndicator('connecting', 'Đang kết nối lại...');
            }
        };

        stompClient.onStompError = function () {
            setWsIndicator('offline', 'Mất kết nối');
            showError(customerChatAlert, 'Kết nối WebSocket gặp lỗi. Hệ thống đang thử kết nối lại.');
        };

        stompClient.activate();
    }

    function sendTypingState(typing) {
        if (!stompClient || !stompClient.connected || !currentSession) return;
        if (currentConversation && currentConversation.status === 'CLOSED') return;
        stompClient.publish({
            destination: '/app/customer/' + currentSession.roomCode + '/typing',
            body: JSON.stringify({ typing: typing })
        });
    }

    function openChatRoom(session) {
        startSection.classList.add('hidden');
        chatSection.classList.remove('hidden');
        renderedMessageIds.clear();
        customerMessages.innerHTML = '';

        var headers = { 'X-Customer-Token': session.customerToken };
        Promise.all([
            fetch('/api/support/conversations/' + encodeURIComponent(session.roomCode), { headers: headers }),
            fetch('/api/support/conversations/' + encodeURIComponent(session.roomCode) + '/messages', { headers: headers })
        ]).then(function (responses) {
            if (!responses[0].ok || !responses[1].ok) {
                throw new Error('Phiên hỗ trợ trước đó không còn tồn tại.');
            }
            return Promise.all([responses[0].json(), responses[1].json()]);
        }).then(function (results) {
            updateConversationHeader(results[0]);
            results[1].forEach(appendMessage);
            connectWebSocket(session);
            customerMessageInput.focus();
        }).catch(function () {
            clearSession();
        });
    }

    startChatForm.addEventListener('submit', function (e) {
        e.preventDefault();
        hideError(startAlert);

        var payload = {
            customerName: document.getElementById('customerName').value.trim(),
            customerEmail: document.getElementById('customerEmail').value.trim(),
            topic: document.getElementById('topic').value,
            initialMessage: document.getElementById('initialMessage').value.trim()
        };

        btnStartChat.disabled = true;
        btnStartChat.textContent = 'Đang kết nối...';

        fetch('/api/support/conversations', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(payload)
        }).then(function (res) {
            return res.json().then(function (body) {
                if (!res.ok) {
                    throw new Error(body.detail || 'Không thể tạo phiên hỗ trợ');
                }
                return body;
            });
        }).then(function (conv) {
            var session = { roomCode: conv.roomCode, customerToken: conv.customerToken };
            saveSession(session);
            startChatForm.reset();
            openChatRoom(session);
        }).catch(function (err) {
            showError(startAlert, err.message || 'Không thể kết nối máy chủ');
        }).finally(function () {
            btnStartChat.disabled = false;
            btnStartChat.textContent = 'Bắt đầu chat hỗ trợ';
        });
    });

    customerSendForm.addEventListener('submit', function (e) {
        e.preventDefault();
        var content = customerMessageInput.value.trim();
        if (!content || !currentSession) return;
        if (currentConversation && currentConversation.status === 'CLOSED') return;

        if (!stompClient || !stompClient.connected) {
            showError(customerChatAlert, 'Chưa kết nối tới máy chủ WebSocket, vui lòng chờ giây lát.');
            return;
        }

        hideError(customerChatAlert);
        stompClient.publish({
            destination: '/app/customer/' + currentSession.roomCode + '/send',
            body: JSON.stringify({ content: content })
        });
        customerMessageInput.value = '';
        if (isCurrentlyTyping) {
            isCurrentlyTyping = false;
            sendTypingState(false);
        }
    });

    customerMessageInput.addEventListener('input', function () {
        if (!isCurrentlyTyping) {
            isCurrentlyTyping = true;
            sendTypingState(true);
        }
        if (typingTimeout) {
            clearTimeout(typingTimeout);
        }
        typingTimeout = setTimeout(function () {
            isCurrentlyTyping = false;
            sendTypingState(false);
        }, 1600);
    });

    document.getElementById('btnNewSession').addEventListener('click', clearSession);
    document.getElementById('btnNewSessionClosed').addEventListener('click', clearSession);

    try {
        var savedRaw = localStorage.getItem(STORAGE_KEY);
        if (savedRaw) {
            var parsed = JSON.parse(savedRaw);
            if (parsed && parsed.roomCode && parsed.customerToken) {
                currentSession = parsed;
                openChatRoom(parsed);
            }
        }
    } catch (ignored) {
        localStorage.removeItem(STORAGE_KEY);
    }
})();
