const ExcelJS = require('exceljs');

const PRESENT_STATUSES = new Set(['present', 'approved', 'manual']);
const MONTH_NAMES = [
  'January',
  'February',
  'March',
  'April',
  'May',
  'June',
  'July',
  'August',
  'September',
  'October',
  'November',
  'December',
];
const SHORT_MONTH_NAMES = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

function toShiftedDate(dateInput, tzOffsetMinutes = 0) {
  const d = new Date(dateInput);
  if (Number.isNaN(d.getTime())) return null;
  return new Date(d.getTime() + tzOffsetMinutes * 60 * 1000);
}

function formatIsoDay(shiftedDate) {
  const y = shiftedDate.getUTCFullYear();
  const m = String(shiftedDate.getUTCMonth() + 1).padStart(2, '0');
  const d = String(shiftedDate.getUTCDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

function formatDisplayDate(isoDay) {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(isoDay || '');
  if (!match) return isoDay || '';
  return `${match[3]}-${match[2]}-${match[1]}`;
}

function formatColumnDay(isoDay) {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(isoDay || '');
  if (!match) return isoDay || '';
  const mIdx = parseInt(match[2], 10) - 1;
  const mon = SHORT_MONTH_NAMES[mIdx] || match[2];
  return `${match[3]} ${mon}`;
}

function formatMonthTitle(ym) {
  const match = /^(\d{4})-(\d{2})$/.exec(ym || '');
  if (!match) return ym || '';
  const mIdx = parseInt(match[2], 10) - 1;
  return `${MONTH_NAMES[mIdx] || match[2]} ${match[1]}`;
}

function formatTime12h(dateInput, tzOffsetMinutes = 0) {
  const shifted = toShiftedDate(dateInput, tzOffsetMinutes);
  if (!shifted) return '';
  const hh24 = shifted.getUTCHours();
  const min = String(shifted.getUTCMinutes()).padStart(2, '0');
  const ampm = hh24 >= 12 ? 'PM' : 'AM';
  const hh12 = String(hh24 % 12 || 12).padStart(2, '0');
  return `${hh12}:${min} ${ampm}`;
}

function daysInMonth(year, month1Based) {
  return new Date(Date.UTC(year, month1Based, 0)).getUTCDate();
}

function sanitizeFilenamePart(raw) {
  return (raw || '')
    .toString()
    .replace(/[/\\:*?"<>|]/g, '_')
    .replace(/\s+/g, ' ')
    .trim();
}

/**
 * Formats downloadable XLSX filename matching the user's selected filter mode:
 * 1. Date Range / Multi-day: "Attendance of <subject> <div> <start date - end date>.xlsx"
 * 2. Month:                  "Attendance <subject> <div> <Month>.xlsx"
 * 3. Single Date:            "Attendance <subject> <div> <date>.xlsx"
 */
function buildExportFilename({
  subjectLabel,
  divisionLabel,
  filterMode,
  date,
  month,
  startDate,
  endDate,
  sessions,
  tzOffsetMinutes = 0,
}) {
  const subj = sanitizeFilenamePart(subjectLabel || 'All Subjects');
  const div = sanitizeFilenamePart(divisionLabel || 'All Divs');

  if (filterMode === 'month' && month) {
    const mTitle = sanitizeFilenamePart(formatMonthTitle(month));
    return `Attendance ${subj} ${div} ${mTitle}.xlsx`;
  }

  if (filterMode === 'date' && date) {
    const dStr = sanitizeFilenamePart(formatDisplayDate(date));
    return `Attendance ${subj} ${div} ${dStr}.xlsx`;
  }

  if (filterMode === 'range' && startDate && endDate) {
    const sStr = sanitizeFilenamePart(formatDisplayDate(startDate));
    const eStr = sanitizeFilenamePart(formatDisplayDate(endDate));
    return `Attendance of ${subj} ${div} ${sStr} - ${eStr}.xlsx`;
  }

  // Default (unfiltered "Any Date"): derive min..max session dates
  const isoDays = sessions
    .map((s) => toShiftedDate(s.startTime, tzOffsetMinutes))
    .filter(Boolean)
    .map(formatIsoDay)
    .sort();

  const startIso = isoDays[0] || formatIsoDay(toShiftedDate(new Date(), tzOffsetMinutes));
  const endIso = isoDays[isoDays.length - 1] || startIso;
  return `Attendance of ${subj} ${div} ${formatDisplayDate(startIso)} - ${formatDisplayDate(endIso)}.xlsx`;
}

/**
 * Builds chronological month blocks (each containing an array of YYYY-MM-DD column keys).
 * Different months are laid out side-by-side and separated by a blank column in the sheet.
 */
function buildMonthColumnGroups({ filterMode, date, month, startDate, endDate, groupSessions, tzOffsetMinutes }) {
  if (filterMode === 'date' && date) {
    const ym = date.slice(0, 7);
    return [{ ym, title: formatMonthTitle(ym), days: [date] }];
  }

  if (filterMode === 'month' && month) {
    const [yStr, mStr] = month.split('-');
    const year = parseInt(yStr, 10);
    const mon = parseInt(mStr, 10);
    const total = daysInMonth(year, mon);
    const days = [];
    for (let d = 1; d <= total; d++) {
      days.push(`${yStr}-${mStr}-${String(d).padStart(2, '0')}`);
    }
    return [{ ym: month, title: formatMonthTitle(month), days }];
  }

  if (filterMode === 'range' && startDate && endDate) {
    const groups = new Map();
    const cur = new Date(`${startDate}T00:00:00Z`);
    const end = new Date(`${endDate}T00:00:00Z`);
    while (cur <= end) {
      const iso = formatIsoDay(cur);
      const ym = iso.slice(0, 7);
      if (!groups.has(ym)) {
        groups.set(ym, { ym, title: formatMonthTitle(ym), days: [] });
      }
      groups.get(ym).days.push(iso);
      cur.setUTCDate(cur.getUTCDate() + 1);
    }
    return Array.from(groups.values());
  }

  // Unfiltered ("Any Date"): full calendar days from start to end of each month present in sessions
  const monthsPresent = Array.from(
    new Set(
      groupSessions
        .map((s) => toShiftedDate(s.startTime, tzOffsetMinutes))
        .filter(Boolean)
        .map((d) => formatIsoDay(d).slice(0, 7))
    )
  ).sort();

  return monthsPresent.map((ym) => {
    const [yStr, mStr] = ym.split('-');
    const total = daysInMonth(parseInt(yStr, 10), parseInt(mStr, 10));
    const days = [];
    for (let d = 1; d <= total; d++) {
      days.push(`${yStr}-${mStr}-${String(d).padStart(2, '0')}`);
    }
    return { ym, title: formatMonthTitle(ym), days };
  });
}

function buildTimePeriodLabel(groupSessions, tzOffsetMinutes) {
  if (!groupSessions || groupSessions.length === 0) return '-';
  if (groupSessions.length === 1) {
    const s = groupSessions[0];
    const startStr = formatTime12h(s.startTime, tzOffsetMinutes);
    const endDate = s.endTime
      ? new Date(s.endTime)
      : new Date(new Date(s.startTime).getTime() + (s.durationSeconds || 120) * 1000);
    const endStr = formatTime12h(endDate, tzOffsetMinutes);
    return startStr && endStr ? `${startStr} - ${endStr}` : startStr || '-';
  }

  const starts = groupSessions.map((s) => new Date(s.startTime).getTime()).filter((t) => !Number.isNaN(t));
  if (starts.length === 0) return `${groupSessions.length} sessions`;
  const minTime = Math.min(...starts);
  const maxTime = Math.max(...starts);
  const minDay = formatDisplayDate(formatIsoDay(toShiftedDate(minTime, tzOffsetMinutes)));
  const maxDay = formatDisplayDate(formatIsoDay(toShiftedDate(maxTime, tzOffsetMinutes)));
  return minDay === maxDay
    ? `${formatTime12h(minTime, tzOffsetMinutes)} - ${formatTime12h(maxTime, tzOffsetMinutes)} (${groupSessions.length} classes)`
    : `${minDay} to ${maxDay} (${groupSessions.length} classes)`;
}

function styleHeaderCell(cell, bgHex = 'FF6B5B7B', fgHex = 'FFF5F3F7') {
  cell.font = { bold: true, color: { argb: fgHex }, size: 11 };
  cell.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: bgHex } };
  cell.alignment = { vertical: 'middle', horizontal: 'center' };
  cell.border = {
    top: { style: 'thin', color: { argb: 'FF2B2B2E' } },
    bottom: { style: 'thin', color: { argb: 'FF2B2B2E' } },
    left: { style: 'thin', color: { argb: 'FF46464D' } },
    right: { style: 'thin', color: { argb: 'FF46464D' } },
  };
}

/**
 * Generates an XLSX attendance register workbook with top metadata and month-grouped date columns.
 */
async function buildAttendanceWorkbook({
  sessions,
  enrolledUsers,
  attendanceRecords,
  teacherName,
  filterMode = 'all',
  date = null,
  month = null,
  startDate = null,
  endDate = null,
  tzOffsetMinutes = 0,
}) {
  const workbook = new ExcelJS.Workbook();
  workbook.creator = 'GAMS Attendance';
  workbook.created = new Date();

  const userById = new Map();
  for (const u of enrolledUsers) {
    userById.set(u._id.toString(), u);
  }

  const recordMap = new Map();
  for (const rec of attendanceRecords) {
    recordMap.set(`${rec.sessionId.toString()}:${rec.studentId.toString()}`, rec);
  }

  // Group sessions by (courseId + division) so each register sheet has clean metadata
  const groupMap = new Map();
  for (const s of sessions) {
    const course = s.courseId;
    const cId = course ? course._id.toString() : 'unknown';
    const key = `${cId}:${s.division}`;
    if (!groupMap.has(key)) {
      groupMap.set(key, { course, division: s.division, sessions: [] });
    }
    groupMap.get(key).sessions.push(s);
  }

  const usedSheetNames = new Set();

  for (const group of groupMap.values()) {
    const course = group.course;
    const courseCode = course ? course.code : 'Subject';
    const courseName = course ? course.name : '';
    const semester = course ? course.semester : (group.sessions[0]?.semester || 7);

    let baseTab = `${courseCode} Div ${group.division}`.replace(/[*?:\\/\[\]]/g, '').slice(0, 31);
    let tabName = baseTab;
    let idx = 2;
    while (usedSheetNames.has(tabName)) {
      const suffix = ` (${idx++})`;
      tabName = `${baseTab.slice(0, 31 - suffix.length)}${suffix}`;
    }
    usedSheetNames.add(tabName);

    const sheet = workbook.addWorksheet(tabName, {
      views: [{ state: 'frozen', xSplit: 3, ySplit: 6 }],
    });

    const monthGroups = buildMonthColumnGroups({
      filterMode,
      date,
      month,
      startDate,
      endDate,
      groupSessions: group.sessions,
      tzOffsetMinutes,
    });

    // Map day -> list of sessions held on that calendar date
    const sessionsByDay = new Map();
    for (const s of group.sessions) {
      const shifted = toShiftedDate(s.startTime, tzOffsetMinutes);
      if (!shifted) continue;
      const dayKey = formatIsoDay(shifted);
      if (!sessionsByDay.has(dayKey)) sessionsByDay.set(dayKey, []);
      sessionsByDay.get(dayKey).push(s);
    }

    const displayFilterDate = (() => {
      if (filterMode === 'month' && month) return formatMonthTitle(month);
      if (filterMode === 'date' && date) return formatDisplayDate(date);
      if (filterMode === 'range' && startDate && endDate) {
        return `${formatDisplayDate(startDate)} - ${formatDisplayDate(endDate)}`;
      }
      const allDays = monthGroups.flatMap((mg) => mg.days).sort();
      return allDays.length > 0
        ? `${formatDisplayDate(allDays[0])} - ${formatDisplayDate(allDays[allDays.length - 1])}`
        : '-';
    })();

    const timePeriodLabel = buildTimePeriodLabel(group.sessions, tzOffsetMinutes);

    // Top Metadata Rows (1..4) matching requested labels: Div, Date, Time Period, Teacher Name, Semester
    const titleRow = sheet.addRow([`Attendance Register - ${courseCode}${courseName ? ` (${courseName})` : ''}`]);
    titleRow.height = 24;
    titleRow.getCell(1).font = { bold: true, size: 13, color: { argb: 'FF2B2B2E' } };

    const metaRow1 = sheet.addRow([
      'Div',
      group.division,
      'Date',
      displayFilterDate,
      'Time Period',
      timePeriodLabel,
    ]);
    const metaRow2 = sheet.addRow([
      'Teacher Name',
      teacherName || 'Teacher',
      'Semester',
      `Semester ${semester}`,
      'Subject',
      courseCode,
    ]);
    for (const mr of [metaRow1, metaRow2]) {
      mr.height = 20;
      [1, 3, 5].forEach((cIdx) => {
        mr.getCell(cIdx).font = { bold: true, size: 10.5, color: { argb: 'FF6B5B7B' } };
      });
      [2, 4, 6].forEach((cIdx) => {
        mr.getCell(cIdx).font = { bold: false, size: 10.5, color: { argb: 'FF2B2B2E' } };
      });
    }

    sheet.addRow([]); // Row 4 spacer

    // Build layout column descriptors with a blank separator column between different months
    const layoutCols = [];
    monthGroups.forEach((mg, mgIdx) => {
      if (mgIdx > 0) {
        layoutCols.push({ type: 'blank', monthTitle: '' });
      }
      mg.days.forEach((dayKey, dayIdx) => {
        layoutCols.push({
          type: 'day',
          dayKey,
          label: formatColumnDay(dayKey),
          monthTitle: dayIdx === 0 ? mg.title : '',
          monthGroupIndex: mgIdx,
        });
      });
    });

    // Row 5: Month Headers above date columns (leaving blank columns blank)
    const monthBannerValues = ['', '', ''];
    for (const col of layoutCols) {
      monthBannerValues.push(col.type === 'day' ? col.monthTitle : '');
    }
    monthBannerValues.push('', 'Summary', '', '', '');
    const monthBannerRow = sheet.addRow(monthBannerValues);
    monthBannerRow.height = 20;

    // Style & merge month banners cleanly across each month block
    let colCursor = 4;
    monthGroups.forEach((mg, mgIdx) => {
      if (mgIdx > 0) {
        colCursor++; // skip blank separator column
      }
      const startCol = colCursor;
      const endCol = colCursor + mg.days.length - 1;
      for (let c = startCol; c <= endCol; c++) {
        styleHeaderCell(monthBannerRow.getCell(c), 'FF2B2B2E', 'FFF2C14E');
      }
      if (endCol > startCol) {
        sheet.mergeCells(5, startCol, 5, endCol);
      }
      colCursor = endCol + 1;
    });
    const summaryStartCol = colCursor + 1;
    for (let c = summaryStartCol; c <= summaryStartCol + 3; c++) {
      styleHeaderCell(monthBannerRow.getCell(c), 'FF2B2B2E', 'FFF2C14E');
    }
    sheet.mergeCells(5, summaryStartCol, 5, summaryStartCol + 3);

    // Row 6: Main Register Header ("Sl No", "USN", "Name", <dates...>, "", "Classes Held", "Present", "Absent", "%")
    const headerValues = ['Sl No', 'USN', 'Name'];
    for (const col of layoutCols) {
      headerValues.push(col.type === 'day' ? col.label : '');
    }
    headerValues.push('', 'Classes Held', 'Present', 'Absent', 'Attendance %');

    const headerRow = sheet.addRow(headerValues);
    headerRow.height = 24;
    for (let c = 1; c <= 3; c++) {
      styleHeaderCell(headerRow.getCell(c), 'FF6B5B7B', 'FFF5F3F7');
    }
    layoutCols.forEach((col, i) => {
      const cIdx = 4 + i;
      if (col.type === 'day') {
        styleHeaderCell(headerRow.getCell(cIdx), 'FF6B5B7B', 'FFF5F3F7');
      }
    });
    for (let c = summaryStartCol; c <= summaryStartCol + 3; c++) {
      styleHeaderCell(headerRow.getCell(c), 'FF6B5B7B', 'FFF5F3F7');
    }

    // Gather enrolled students for this course + division sorted by USN
    const rawIds = course && Array.isArray(course.studentIds) ? course.studentIds : [];
    const enrolledInDiv = rawIds
      .map((id) => userById.get(id.toString()))
      .filter((u) => u && (u.division || 'A') === group.division)
      .sort((a, b) => a.collegeId.localeCompare(b.collegeId));

    // Student rows
    enrolledInDiv.forEach((st, stIdx) => {
      let totalHeld = 0;
      let totalPresent = 0;
      let totalAbsent = 0;

      const rowValues = [stIdx + 1, st.collegeId, st.name];
      const cellMarkers = [];

      for (const col of layoutCols) {
        if (col.type === 'blank') {
          rowValues.push('');
          cellMarkers.push(null);
          continue;
        }
        const daySessions = sessionsByDay.get(col.dayKey) || [];
        if (daySessions.length === 0) {
          rowValues.push('');
          cellMarkers.push(null);
          continue;
        }

        let dayPresent = 0;
        let dayReview = 0;
        let dayAbsent = 0;
        for (const ds of daySessions) {
          totalHeld++;
          const rec = recordMap.get(`${ds._id.toString()}:${st._id.toString()}`);
          const rawStatus = rec ? rec.status : 'absent';
          if (PRESENT_STATUSES.has(rawStatus)) {
            dayPresent++;
            totalPresent++;
          } else if (rawStatus === 'review') {
            dayReview++;
          } else {
            dayAbsent++;
            totalAbsent++;
          }
        }

        let cellText;
        let cellState;
        if (daySessions.length === 1) {
          if (dayPresent === 1) {
            cellText = 'Present';
            cellState = 'present';
          } else if (dayReview === 1) {
            cellText = 'Review';
            cellState = 'review';
          } else {
            cellText = 'Absent';
            cellState = 'absent';
          }
        } else if (dayPresent === daySessions.length) {
          cellText = 'Present';
          cellState = 'present';
        } else if (dayAbsent === daySessions.length) {
          cellText = 'Absent';
          cellState = 'absent';
        } else {
          cellText = `Present (${dayPresent}/${daySessions.length})`;
          cellState = 'review';
        }

        rowValues.push(cellText);
        cellMarkers.push(cellState);
      }

      const pct = totalHeld > 0 ? Math.round((totalPresent / totalHeld) * 100) : 0;
      rowValues.push('', totalHeld, totalPresent, totalAbsent, `${pct}%`);

      const dataRow = sheet.addRow(rowValues);
      dataRow.height = 20;
      dataRow.getCell(1).alignment = { horizontal: 'center', vertical: 'middle' };
      dataRow.getCell(2).alignment = { horizontal: 'left', vertical: 'middle' };
      dataRow.getCell(3).alignment = { horizontal: 'left', vertical: 'middle' };

      cellMarkers.forEach((marker, idx) => {
        if (!marker) return;
        const cell = dataRow.getCell(4 + idx);
        cell.alignment = { horizontal: 'center', vertical: 'middle' };
        if (marker === 'present') {
          cell.font = { bold: true, color: { argb: 'FF2E7D32' }, size: 10.5 };
        } else if (marker === 'review') {
          cell.font = { bold: true, color: { argb: 'FFB27A00' }, size: 10.5 };
        } else {
          cell.font = { bold: true, color: { argb: 'FFC62828' }, size: 10.5 };
        }
      });

      for (let c = summaryStartCol; c <= summaryStartCol + 3; c++) {
        dataRow.getCell(c).alignment = { horizontal: 'center', vertical: 'middle' };
        dataRow.getCell(c).font = { bold: true, size: 10.5, color: { argb: 'FF2B2B2E' } };
      }
    });

    // Column widths
    sheet.getColumn(1).width = 8;
    sheet.getColumn(2).width = 16;
    sheet.getColumn(3).width = 24;
    layoutCols.forEach((col, i) => {
      sheet.getColumn(4 + i).width = col.type === 'blank' ? 4 : 11;
    });
    sheet.getColumn(summaryStartCol - 1).width = 4; // spacer before Summary
    sheet.getColumn(summaryStartCol).width = 13;
    sheet.getColumn(summaryStartCol + 1).width = 10;
    sheet.getColumn(summaryStartCol + 2).width = 10;
    sheet.getColumn(summaryStartCol + 3).width = 14;
  }

  return Buffer.from(await workbook.xlsx.writeBuffer());
}

module.exports = {
  buildAttendanceWorkbook,
  buildExportFilename,
  buildMonthColumnGroups,
  formatDisplayDate,
  formatMonthTitle,
};
