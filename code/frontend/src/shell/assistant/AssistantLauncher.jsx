import { useCallback, useEffect, useRef, useState } from 'react';
import PropTypes from 'prop-types';
import { FloatButton, Typography, theme } from 'antd';
import { RobotOutlined } from '@ant-design/icons';
import { assistantService } from './assistantService.js';
import { AssistantDrawer } from './AssistantDrawer.jsx';

export const BUBBLE_TEXT = 'I can help with leave, payslips and more';
export const BUBBLE_MS = 8000;
export const NO_AUTO_OPEN_KEY = 'ai_helper_no_auto_open';

export function seenTodayKey(date = new Date()) {
  // The user's own calendar day, not the UTC one, so "once a day" turns over at their midnight.
  const pad = (n) => String(n).padStart(2, '0');
  const day = `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
  return `ai_helper_seen_${day}`;
}

function readStorage(key) {
  try {
    // eslint-disable-next-line no-restricted-syntax -- W-114.37: "seen today" and opt-out live in browser localStorage.
    return window.localStorage.getItem(key);
  } catch {
    return null;
  }
}

function writeStorage(key, value) {
  try {
    // eslint-disable-next-line no-restricted-syntax -- W-114.37: "seen today" and opt-out live in browser localStorage.
    window.localStorage.setItem(key, value);
  } catch {
    // Ignore storage quota / privacy mode errors.
  }
}

/**
 * The AI helper's floating button and its drawer (W-114.5, W-114.37).
 */
export function AssistantLauncher({ phone = false }) {
  const { token } = theme.useToken();
  const [enabled, setEnabled] = useState(false);
  const [status, setStatus] = useState(null);
  const [home, setHome] = useState(null);
  const [open, setOpen] = useState(false);
  const [bubbleVisible, setBubbleVisible] = useState(false);
  const buttonRef = useRef(null);

  useEffect(() => {
    let live = true;
    assistantService
      .getStatus()
      .then((s) => {
        if (!live) return;
        setStatus(s || null);
        setEnabled(s?.enabled === true);
      })
      .catch(() => {});
    return () => {
      live = false;
    };
  }, []);

  useEffect(() => {
    if (!enabled) return;
    let live = true;
    let timerId = null;

    const loadHome = typeof assistantService.getHome === 'function'
      ? assistantService.getHome()
      : Promise.resolve(null);

    loadHome
      .then((h) => {
        if (!live || !h) return;
        setHome(h);
        const attention = Number(h.attention) || 0;
        const seenKey = seenTodayKey();
        const seenToday = readStorage(seenKey) === '1';
        const noAutoOpen = readStorage(NO_AUTO_OPEN_KEY) === '1';
        if (!seenToday) {
          writeStorage(seenKey, '1');
          if (!phone && attention > 0 && !noAutoOpen) {
            setOpen(true);
          } else {
            setBubbleVisible(true);
            timerId = setTimeout(() => {
              if (live) setBubbleVisible(false);
            }, BUBBLE_MS);
          }
        }
      })
      .catch(() => {});

    return () => {
      live = false;
      if (timerId) clearTimeout(timerId);
    };
  }, [enabled, phone]);

  // The usage line after each answer; a failed refresh keeps the last line.
  const refreshStatus = useCallback(() => {
    assistantService
      .getStatus()
      .then((s) => {
        if (s) setStatus(s);
      })
      .catch(() => {});
  }, []);

  const disableAutoOpen = useCallback(() => {
    writeStorage(NO_AUTO_OPEN_KEY, '1');
  }, []);

  const focusButton = useCallback(() => {
    const el = buttonRef.current || document.getElementById('btn-ai-helper');
    el?.focus?.();
  }, []);

  if (!enabled) return null;

  const attention = Number(home?.attention) || 0;

  return (
    <>
      {bubbleVisible && !open && (
        <div
          role="status"
          data-testid="assistant-bubble"
          onClick={() => {
            setBubbleVisible(false);
            setOpen(true);
          }}
          style={{
            position: 'fixed',
            right: 84,
            bottom: 28,
            zIndex: 1000,
            maxWidth: 260,
            padding: '8px 12px',
            borderRadius: token.borderRadiusLG,
            background: token.colorBgElevated,
            border: `1px solid ${token.colorBorderSecondary}`,
            boxShadow: token.boxShadowSecondary,
            cursor: 'pointer',
          }}
        >
          <Typography.Text style={{ fontSize: 13 }}>{BUBBLE_TEXT}</Typography.Text>
        </div>
      )}
      <FloatButton
        ref={buttonRef}
        id="btn-ai-helper"
        type="primary"
        icon={<RobotOutlined />}
        badge={attention > 0 ? { count: attention } : undefined}
        aria-label="Ask the AI helper"
        tooltip="Ask the AI helper"
        onClick={() => {
          setBubbleVisible(false);
          setOpen(true);
        }}
      />
      <AssistantDrawer
        open={open}
        onClose={() => setOpen(false)}
        phone={phone}
        status={status}
        home={home}
        onDisableAutoOpen={disableAutoOpen}
        onAnswered={refreshStatus}
        onClosed={focusButton}
      />
    </>
  );
}

AssistantLauncher.propTypes = {
  phone: PropTypes.bool,
};
