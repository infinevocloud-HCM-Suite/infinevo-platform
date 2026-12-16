import PropTypes from 'prop-types';
import { Badge, Button, Space, Typography, theme } from 'antd';
import { ArrowRightOutlined, MessageOutlined } from '@ant-design/icons';

const { Text, Link } = Typography;

export const HOME_HEADING = 'I can help you with';
export const DONT_OPEN_LABEL = "Don't open by itself";

/**
 * Role-specific home tiles shown when the AI helper opens with an empty chat (W-114.37).
 */
export function AssistantHome({ tiles, onPick, onNavigate, onDisableAutoOpen }) {
  const { token } = theme.useToken();
  const list = Array.isArray(tiles) ? tiles : [];

  return (
    <div data-testid="assistant-home" style={{ padding: '4px 0' }}>
      <Text strong style={{ display: 'block', marginBottom: 12 }}>
        {HOME_HEADING}
      </Text>
      <Space direction="vertical" size="small" style={{ width: '100%' }}>
        {list.map((tile) => {
          const isScreen = tile.kind === 'OPEN_SCREEN';
          const count = Number(tile.count) || 0;
          return (
            <Button
              key={tile.id}
              block
              style={{
                height: 'auto',
                padding: '10px 12px',
                textAlign: 'left',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                borderColor: count > 0 ? token.colorWarningBorder : token.colorBorderSecondary,
              }}
              onClick={() => {
                if (isScreen && tile.route) {
                  onNavigate?.(tile.route);
                } else if (tile.prompt) {
                  onPick?.(tile.prompt);
                }
              }}
            >
              <div style={{ flex: 1, minWidth: 0 }}>
                <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <Text strong style={{ whiteSpace: 'normal' }}>
                    {count > 0 ? `${tile.label} (${count})` : tile.label}
                  </Text>
                  {count > 0 && <Badge count={count} />}
                </div>
                {tile.hint && (
                  <Text type="secondary" style={{ display: 'block', fontSize: 12, whiteSpace: 'normal' }}>
                    {tile.hint}
                  </Text>
                )}
              </div>
              {isScreen ? (
                <ArrowRightOutlined style={{ color: token.colorTextSecondary, marginLeft: 8 }} />
              ) : (
                <MessageOutlined style={{ color: token.colorTextSecondary, marginLeft: 8 }} />
              )}
            </Button>
          );
        })}
      </Space>
      {onDisableAutoOpen && (
        <div style={{ marginTop: 12, textAlign: 'right' }}>
          <Link onClick={onDisableAutoOpen} data-testid="btn-ai-dont-open" style={{ fontSize: 12 }}>
            {DONT_OPEN_LABEL}
          </Link>
        </div>
      )}
    </div>
  );
}

AssistantHome.propTypes = {
  tiles: PropTypes.arrayOf(
    PropTypes.shape({
      id: PropTypes.string.isRequired,
      label: PropTypes.string.isRequired,
      count: PropTypes.number,
      hint: PropTypes.string,
      kind: PropTypes.oneOf(['OPEN_SCREEN', 'ASK']).isRequired,
      prompt: PropTypes.string,
      route: PropTypes.string,
    }),
  ),
  onPick: PropTypes.func,
  onNavigate: PropTypes.func,
  onDisableAutoOpen: PropTypes.func,
};
