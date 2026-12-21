(function () {
    'use strict';

    var csrfToken = document.querySelector('meta[name="_csrf"]').getAttribute('content');
    var csrfHeader = document.querySelector('meta[name="_csrf_header"]').getAttribute('content');

    var stompClient = null;
    var conversationsMap = new Map();
    var activeRoomCode = null;
    var activeFilterStatus = '';
    var searchKeyword = '';
    var roomSub = null;
    var typingSub = null;
    var renderedMessageIds = new Set();
    var hasConnectedOnce = false;
    var typingTimeout = null;
    var isCurrentlyTyping = false;
    var remoteTypingClearTimer = null;

    var agentWsDot = document.getElementById('agentWsDot');
    var agentWsLabel = document.getElementById('agentWsLabel');
    var totalConvCount = document.getElementById('totalConvCount');
    var convSearchInput = document.getElementById('convSearchInput');
    var statusFilterTabs = document.getElementById('statusFilterTabs');
    var conversationList = document.getElementById('conversationList');

    var agentEmptyState = document.getElementById('agentEmptyState');
    var agentActiveChat = document.getElementById('agentActiveChat');
    var activeCustomerName = document.getElementById('activeCustomerName');
    var activeRoomCodeEl = document.getElementById('activeRoomCode');
    var activeStatusBadge = document.getElementById('activeStatusBadge');
    var activeSubInfo = document.getElementById('activeSubInfo');
    var agentMessages = document.getElementById('agentMessages');
    var agentTypingBar = document.getElementById('agentTypingBar');
    var agentQuickReplies = document.getElementById('agentQuickReplies');
    var agentSendForm = document.getElementById('agentSendForm');
    var agentMessageInput = document.getElementById('agentMessageInput');
    var agentClosedBanner = document.getElementById('agentClosedBanner');
    var agentChatAlert = document.getElementById('agentChatAlert');

    var btnAssignConv = document.getElementById('btnAssignConv');
    var btnCloseConv = document.getElementById('btnCloseConv');
    var btnReopenConv = document.getElementById('btnReopenConv');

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
        if (status === 'ACTIVE') return { text: 'Đang hỗ trợ', cls: 'badge-active' };
        if (status === 'CLOSED') return { text: 'Đã đóng', cls: 'badge-closed' };
        return { text: 'Đang chờ', cls: 'badge-waiting' };
    }

    function setWsIndicator(state, label) {
        agentWsDot.className = 'ws-dot ' + state;
        agentWsLabel.textContent = label;
    }

    function showError(msg) {
        agentChatAlert.textContent = msg;
        agentChatAlert.classList.remove('hidden');
    }

    function hideError() {
        agentChatAlert.textContent = '';
        agentChatAlert.classList.add('hidden');
    }

    function handleAuthRedirect(res) {
        if (res && res.status === 401) {
            window.location.href = '/login';
            return true;
        }
        return false;
    }

    function postAgentAction(url) {
        var headers = {};
        headers[csrfHeader] = csrfToken;
        return fetch(url, { method: 'POST', headers: headers }).then(function (res) {
            if (handleAuthRedirect(res)) {
                throw new Error('Phiên đăng nhập đã hết hạn');
            }
            return res;
        });
    }

    function getFilteredConversations() {
        var list = Array.from(conversationsMap.values());
        if (activeFilterStatus) {
            list = list.filter(function (c) { return c.status === activeFilterStatus; });
        }
        if (searchKeyword) {
            var q = searchKeyword.toLowerCase();
            list = list.filter(function (c) {
                return (c.customerName && c.customerName.toLowerCase().indexOf(q) !== -1)
                    || (c.customerEmail && c.customerEmail.toLowerCase().indexOf(q) !== -1)
                    || (c.roomCode && c.roomCode.toLowerCase().indexOf(q) !== -1)
                    || (c.topic && c.topic.toLowerCase().indexOf(q) !== -1);
            });
        }
        list.sort(function (a, b) {
            var ta = a.lastMessageAt ? new Date(a.lastMessageAt).getTime() : 0;
            var tb = b.lastMessageAt ? new Date(b.lastMessageAt).getTime() : 0;
            return tb - ta;
        });
        return list;
    }

    function renderConversationList() {
        var items = getFilteredConversations();
        totalConvCount.textContent = conversationsMap.size + ' phiên';

        if (!items.length) {
            conversationList.innerHTML = '<div style="padding:20px;font-size:13px;color:#64748b;">Không có phiên hỗ trợ phù hợp.</div>';
            return;
        }

        conversationList.innerHTML = items.map(function (c) {
            var meta = statusMeta(c.status);
            var selectedCls = c.roomCode === activeRoomCode ? ' selected' : '';
            var onlineDot = '<span class="ws-dot ' + (c.customerOnline ? 'online' : '') + '" title="' + (c.customerOnline ? 'Khách đang online' : 'Khách offline') + '"></span>';
            var unreadBadge = c.unreadForAgent > 0
                ? '<span class="badge badge-unread">' + escapeHtml(c.unreadForAgent) + '</span>'
                : '';

            return '<div class="conv-item' + selectedCls + '" data-room="' + escapeHtml(c.roomCode) + '">' +
                '<div class="conv-item-top">' +
                '<span class="conv-customer">' + onlineDot + '<span>' + escapeHtml(c.customerName) + '</span></span>' +
                '<span class="conv-time">' + escapeHtml(formatTime(c.lastMessageAt)) + '</span>' +
                '</div>' +
                '<div class="conv-topic">' +
                '<span>' + escapeHtml(c.topic) + '</span>' +
                '<span style="display:inline-flex;align-items:center;gap:5px;">' + unreadBadge +
                '<span class="badge ' + meta.cls + '">' + escapeHtml(meta.text) + '</span></span>' +
                '</div>' +
                '<div class="conv-preview">' + escapeHtml(c.lastMessagePreview || 'Chưa có tin nhắn') + '</div>' +
                '</div>';
        }).join('');
    }

    function updateActiveHeader() {
        if (!activeRoomCode || !conversationsMap.has(activeRoomCode)) return;
        var conv = conversationsMap.get(activeRoomCode);
        activeCustomerName.textContent = conv.customerName;
        activeRoomCodeEl.textContent = conv.roomCode;

        var meta = statusMeta(conv.status);
        activeStatusBadge.className = 'badge ' + meta.cls;
        activeStatusBadge.textContent = meta.text;

        var onlineText = conv.customerOnline ? 'Khách đang online' : 'Khách offline';
        var agentText = conv.assignedAgentName ? ' · Phụ trách: ' + conv.assignedAgentName : ' · Chưa phân công';
        activeSubInfo.textContent = conv.customerEmail + ' · ' + conv.topic + ' · ' + onlineText + agentText;

        var isClosed = conv.status === 'CLOSED';
        btnAssignConv.classList.toggle('hidden', conv.status !== 'WAITING');
        btnCloseConv.classList.toggle('hidden', isClosed);
        btnReopenConv.classList.toggle('hidden', !isClosed);

        agentQuickReplies.classList.toggle('hidden', isClosed);
        agentSendForm.classList.toggle('hidden', isClosed);
        agentClosedBanner.classList.toggle('hidden', !isClosed);
        if (isClosed) {
            agentTypingBar.textContent = '';
        }
    }

    function appendMessage(msg) {
        if (msg.id && renderedMessageIds.has(msg.id)) return;
        if (msg.id) renderedMessageIds.add(msg.id);

        var row = document.createElement('div');
        if (msg.senderType === 'SYSTEM') {
            row.className = 'msg-row system';
            row.innerHTML = '<div class="msg-system-pill">' + escapeHtml(msg.content) + '</div>';
        } else {
            var isMine = msg.senderType === 'AGENT';
            row.className = 'msg-row ' + (isMine ? 'mine' : 'theirs');
            row.innerHTML =
                '<div class="msg-meta">' + escapeHtml(msg.senderName) + ' · ' + escapeHtml(formatTime(msg.createdAt)) + '</div>' +
                '<div class="msg-bubble">' + escapeHtml(msg.content) + '</div>';
        }

        agentMessages.appendChild(row);
        agentMessages.scrollTop = agentMessages.scrollHeight;
    }

    function unsubscribeActiveRoom() {
        if (roomSub) {
            try { roomSub.unsubscribe(); } catch (ignored) {}
            roomSub = null;
        }
        if (typingSub) {
            try { typingSub.unsubscribe(); } catch (ignored) {}
            typingSub = null;
        }
    }

    function subscribeActiveRoom(roomCode) {
        unsubscribeActiveRoom();
        if (!stompClient || !stompClient.connected || !roomCode) return;

        roomSub = stompClient.subscribe('/topic/conversations/' + roomCode, function (frame) {
            var msg = JSON.parse(frame.body);
            if (msg.roomCode !== activeRoomCode) return;
            appendMessage(msg);
            if (msg.senderType === 'CUSTOMER') {
                postAgentAction('/api/agent/conversations/' + encodeURIComponent(roomCode) + '/read')
                    .catch(function () {
                        // Ignore transient read-ack failure
                    });
            }
        });

        typingSub = stompClient.subscribe('/topic/conversations/' + roomCode + '/typing', function (frame) {
            var ev = JSON.parse(frame.body);
            if (ev.roomCode !== activeRoomCode || ev.senderType !== 'CUSTOMER') return;
            if (remoteTypingClearTimer) clearTimeout(remoteTypingClearTimer);
            if (ev.typing) {
                agentTypingBar.textContent = (ev.senderName || 'Khách hàng') + ' đang nhập...';
                remoteTypingClearTimer = setTimeout(function () {
                    agentTypingBar.textContent = '';
                }, 3000);
            } else {
                agentTypingBar.textContent = '';
            }
        });
    }

    function selectConversation(roomCode) {
        if (!conversationsMap.has(roomCode)) return;
        activeRoomCode = roomCode;
        renderedMessageIds.clear();
        agentMessages.innerHTML = '';
        agentTypingBar.textContent = '';
        hideError();

        agentEmptyState.classList.add('hidden');
        agentActiveChat.classList.remove('hidden');

        var localConv = conversationsMap.get(roomCode);
        localConv.unreadForAgent = 0;
        renderConversationList();
        updateActiveHeader();

        fetch('/api/agent/conversations/' + encodeURIComponent(roomCode) + '/messages')
            .then(function (res) {
                if (handleAuthRedirect(res)) return null;
                if (!res.ok) throw new Error('Không thể tải lịch sử tin nhắn');
                return res.json();
            })
            .then(function (messages) {
                if (!messages || activeRoomCode !== roomCode) return;
                messages.forEach(appendMessage);
                subscribeActiveRoom(roomCode);
                agentMessageInput.focus();
            })
            .catch(function (err) {
                showError(err.message);
            });
    }

    function loadInitialConversations() {
        fetch('/api/agent/conversations')
            .then(function (res) {
                if (handleAuthRedirect(res)) return null;
                if (!res.ok) throw new Error('Không thể tải danh sách phiên hỗ trợ');
                return res.json();
            })
            .then(function (list) {
                if (!list) return;
                conversationsMap.clear();
                list.forEach(function (c) {
                    conversationsMap.set(c.roomCode, c);
                });
                renderConversationList();
                if (activeRoomCode && conversationsMap.has(activeRoomCode)) {
                    updateActiveHeader();
                }
            })
            .catch(function (err) {
                conversationList.innerHTML = '<div style="padding:18px;color:#b91c1c;font-size:13px;">' + escapeHtml(err.message) + '</div>';
            });
    }

    function resyncActiveMessages(roomCode) {
        fetch('/api/agent/conversations/' + encodeURIComponent(roomCode) + '/messages')
            .then(function (res) {
                if (handleAuthRedirect(res) || !res.ok) return null;
                return res.json();
            })
            .then(function (messages) {
                if (!messages || activeRoomCode !== roomCode) return;
                messages.forEach(appendMessage);
            })
            .catch(function () {
                // Ignore transient error on reconnect resync
            });
    }

    function connectWebSocket() {
        setWsIndicator('connecting', 'Đang kết nối...');

        stompClient = new StompJs.Client({
            webSocketFactory: function () {
                return new SockJS('/ws');
            },
            reconnectDelay: 4000,
            heartbeatIncoming: 10000,
            heartbeatOutgoing: 10000
        });

        stompClient.onConnect = function () {
            var isReconnect = hasConnectedOnce;
            hasConnectedOnce = true;
            setWsIndicator('online', 'Đã kết nối Realtime');

            if (isReconnect) {
                loadInitialConversations();
                if (activeRoomCode) {
                    resyncActiveMessages(activeRoomCode);
                }
            }

            stompClient.subscribe('/topic/agent/conversations', function (frame) {
                var conv = JSON.parse(frame.body);
                if (conv.roomCode === activeRoomCode) {
                    conv.unreadForAgent = 0;
                }
                conversationsMap.set(conv.roomCode, conv);
                renderConversationList();
                if (conv.roomCode === activeRoomCode) {
                    updateActiveHeader();
                }
            });

            stompClient.subscribe('/topic/agent/presence', function (frame) {
                var presence = JSON.parse(frame.body);
                if (conversationsMap.has(presence.roomCode)) {
                    conversationsMap.get(presence.roomCode).customerOnline = !!presence.online;
                    renderConversationList();
                    if (presence.roomCode === activeRoomCode) {
                        updateActiveHeader();
                    }
                }
            });

            if (activeRoomCode) {
                subscribeActiveRoom(activeRoomCode);
            }
        };

        stompClient.onWebSocketClose = function () {
            setWsIndicator('connecting', 'Đang kết nối lại...');
        };

        stompClient.onStompError = function () {
            setWsIndicator('offline', 'Lỗi kết nối');
        };

        stompClient.activate();
    }

    function sendTypingState(typing) {
        if (!stompClient || !stompClient.connected || !activeRoomCode) return;
        stompClient.publish({
            destination: '/app/agent/' + activeRoomCode + '/typing',
            body: JSON.stringify({ typing: typing })
        });
    }

    conversationList.addEventListener('click', function (e) {
        var item = e.target.closest('.conv-item');
        if (!item) return;
        var roomCode = item.getAttribute('data-room');
        if (roomCode) {
            selectConversation(roomCode);
        }
    });

    convSearchInput.addEventListener('input', function () {
        searchKeyword = convSearchInput.value.trim();
        renderConversationList();
    });

    statusFilterTabs.addEventListener('click', function (e) {
        var btn = e.target.closest('.filter-tab');
        if (!btn) return;
        statusFilterTabs.querySelectorAll('.filter-tab').forEach(function (b) {
            b.classList.remove('active');
        });
        btn.classList.add('active');
        activeFilterStatus = btn.getAttribute('data-status') || '';
        renderConversationList();
    });

    agentSendForm.addEventListener('submit', function (e) {
        e.preventDefault();
        var content = agentMessageInput.value.trim();
        if (!content || !activeRoomCode) return;
        if (!stompClient || !stompClient.connected) {
            showError('Chưa kết nối WebSocket, vui lòng chờ giây lát.');
            return;
        }
        hideError();
        stompClient.publish({
            destination: '/app/agent/' + activeRoomCode + '/send',
            body: JSON.stringify({ content: content })
        });
        agentMessageInput.value = '';
        if (isCurrentlyTyping) {
            isCurrentlyTyping = false;
            sendTypingState(false);
        }
    });

    agentMessageInput.addEventListener('input', function () {
        if (!isCurrentlyTyping) {
            isCurrentlyTyping = true;
            sendTypingState(true);
        }
        if (typingTimeout) clearTimeout(typingTimeout);
        typingTimeout = setTimeout(function () {
            isCurrentlyTyping = false;
            sendTypingState(false);
        }, 1600);
    });

    agentQuickReplies.addEventListener('click', function (e) {
        var chip = e.target.closest('.quick-chip');
        if (!chip) return;
        agentMessageInput.value = chip.getAttribute('data-text') || '';
        agentMessageInput.focus();
    });

    btnAssignConv.addEventListener('click', function () {
        if (!activeRoomCode) return;
        postAgentAction('/api/agent/conversations/' + encodeURIComponent(activeRoomCode) + '/assign')
            .then(function (res) {
                if (!res.ok) throw new Error('Không thể tiếp nhận phiên');
                return res.json();
            })
            .then(function (conv) {
                conversationsMap.set(conv.roomCode, conv);
                renderConversationList();
                updateActiveHeader();
            })
            .catch(function (err) { showError(err.message); });
    });

    btnCloseConv.addEventListener('click', function () {
        if (!activeRoomCode) return;
        postAgentAction('/api/agent/conversations/' + encodeURIComponent(activeRoomCode) + '/close')
            .then(function (res) {
                if (!res.ok) throw new Error('Không thể đóng phiên');
                return res.json();
            })
            .then(function (conv) {
                conversationsMap.set(conv.roomCode, conv);
                renderConversationList();
                updateActiveHeader();
            })
            .catch(function (err) { showError(err.message); });
    });

    btnReopenConv.addEventListener('click', function () {
        if (!activeRoomCode) return;
        postAgentAction('/api/agent/conversations/' + encodeURIComponent(activeRoomCode) + '/reopen')
            .then(function (res) {
                if (!res.ok) throw new Error('Không thể mở lại phiên');
                return res.json();
            })
            .then(function (conv) {
                conversationsMap.set(conv.roomCode, conv);
                renderConversationList();
                updateActiveHeader();
            })
            .catch(function (err) { showError(err.message); });
    });

    loadInitialConversations();
    connectWebSocket();
})();
