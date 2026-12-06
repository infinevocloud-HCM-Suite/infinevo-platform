import PropTypes from 'prop-types';
import { Tag } from 'antd';
import { PAN_STATUS } from './payeeLabels.js';

/** VALID, MISSING or INOPERATIVE (W-125.6 §2 row 6). Missing or inoperative means the no-PAN rate applies. */
export function PanStatusTag({ status }) {
  const shown = PAN_STATUS[status];
  if (!shown) return null;
  return (
    <Tag color={shown.color} data-testid="pan-status-tag">
      {shown.label}
    </Tag>
  );
}

PanStatusTag.propTypes = { status: PropTypes.string };
