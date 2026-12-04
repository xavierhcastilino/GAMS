const ExcelJS = require('exceljs');

const PRESENT_STATUSES = new Set(['present', 'approved', 'manual']);

function formatClientDateTime(dateInput, tzOffsetMinutes = 0) {
  if (!dateInput) return { date: '', time: '' };
  const d = new Date(dateInput);
  if (Number.isNaN(d.getTime())) return { date: '', time: '' };
  const shifted = new Date(d.getTime() + tzOffsetMinutes * 60 * 1000);
  const yyyy = shifted.getUTCFullYear();
  const mm = String(shifted.getUTCMonth() + 1).padStart(2, '0');
  const dd = String(shifted.getUTCDate()).padStart(2, '0');
  const hh24 = shifted.getUTCHours();
  const min = String(shifted.getUTCMinutes()).padStart(2, '0');
  const ampm = hh24 >= 12 ? 'PM' : 'AM';
  const hh12 = String(hh24 % 12 || 12).padStart(2, '0');
  return {
    date: `${yyyy}-${mm}-${dd}`,
    time: `${hh12}:${min} ${ampm}`,
  };
}

function styleHeaderRow(row) {
  row.height = 24;
  row.eachCell((cell) => {
    cell.font = { bold: true, color: { argb: 'FFF5F3F7' }, size: 11 };
    cell.fill = {
      type: 'pattern',
      pattern: 'solid',
      fgColor: { argb: 'FF6B5B7B' },
    };
    cell.alignment = { vertical: 'middle', horizontal: 'left' };
    cell.border = {
      bottom: { style: 'thin', color: { argb: 'FF2B2B2E' } },
    };
  });
}

function autoFitColumns(sheet, minWidth = 11, maxWidth = 42) {
  sheet.columns.forEach((col) => {
    let maxLen = minWidth;
    col.eachCell({ includeEmpty: false }, (cell) => {
      const val = cell.value == null ? '' : String(cell.value);
      maxLen = Math.max(maxLen, Math.min(maxWidth, val.length + 3));
    });
    col.width = maxLen;
  });
}

function formatStatusLabel(status) {
  switch (status) {
    case 'present':
      return 'Present';
    case 'approved':
      return 'Approved';
    case 'manual':
      return 'Manual Present';
    case 'review':
      return 'Pending Review';
    case 'rejected':
      return 'Rejected';
    default:
      return 'Absent';
  }
}

/**
 * Builds a multi-sheet XLSX attendance report matching the teacher's active filters.
 */
async function buildAttendanceWorkbook({
  sessions,
  enrolledUsers,
  attendanceRecords,
  filterSummary,
  teacherName,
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

  // Sheet 1: Class Summary
  const summarySheet = workbook.addWorksheet('Class Summary', {
    views: [{ state: 'frozen', ySplit: 6 }],
  });

  summarySheet.addRow(['GAMS Attendance Report']).font = { bold: true, size: 15, color: { argb: 'FF2B2B2E' } };
  summarySheet.addRow(['Teacher', teacherName || 'Teacher']);
  summarySheet.addRow(['Applied Filters', filterSummary || 'All Classes']);
  summarySheet.addRow(['Generated', formatClientDateTime(new Date(), tzOffsetMinutes).date + ' ' + formatClientDateTime(new Date(), tzOffsetMinutes).time]);
  summarySheet.addRow([]);

  const summaryHeader = summarySheet.addRow([
    'Date',
    'Time',
    'Subject Code',
    'Subject Name',
    'Division',
    'Session Status',
    'Present',
    'Pending Review',
    'Absent',
    'Total Enrolled',
    'Attendance %',
  ]);
  styleHeaderRow(summaryHeader);

  // Sheet 2: Detailed Student Attendance
  const detailSheet = workbook.addWorksheet('Student Attendance', {
    views: [{ state: 'frozen', ySplit: 1 }],
  });
  const detailHeader = detailSheet.addRow([
    'Date',
    'Time',
    'Subject Code',
    'Division',
    'USN / College ID',
    'Student Name',
    'Status',
    'Face Match %',
    'Reason / Note',
    'Marked At',
  ]);
  styleHeaderRow(detailHeader);

  // Accumulator for Sheet 3: Per-Student Summary
  const studentRollup = new Map();

  for (const session of sessions) {
    const course = session.courseId;
    const courseCode = course ? course.code : 'N/A';
    const courseName = course ? course.name : '';
    const dt = formatClientDateTime(session.startTime, tzOffsetMinutes);

    const rawIds = course && Array.isArray(course.studentIds) ? course.studentIds : [];
    const enrolledInDiv = rawIds
      .map((id) => userById.get(id.toString()))
      .filter((u) => u && (u.division || 'A') === session.division)
      .sort((a, b) => a.collegeId.localeCompare(b.collegeId));

    let presentCount = 0;
    let reviewCount = 0;
    let absentCount = 0;

    for (const st of enrolledInDiv) {
      const rec = recordMap.get(`${session._id.toString()}:${st._id.toString()}`);
      const rawStatus = rec ? rec.status : 'absent';
      const isPresent = PRESENT_STATUSES.has(rawStatus);

      if (isPresent) presentCount++;
      else if (rawStatus === 'review') reviewCount++;
      else absentCount++;

      const matchPct =
        rec && typeof rec.matchScore === 'number' && rec.matchScore > 0
          ? `${Math.round(rec.matchScore * 100)}%`
          : '';
      const markedDt = rec && rec.markedAt ? formatClientDateTime(rec.markedAt, tzOffsetMinutes) : null;
      const markedStr = markedDt ? `${markedDt.date} ${markedDt.time}`.trim() : '';

      const detailRow = detailSheet.addRow([
        dt.date,
        dt.time,
        courseCode,
        session.division,
        st.collegeId,
        st.name,
        formatStatusLabel(rawStatus),
        matchPct,
        rec?.reviewReason || '',
        markedStr,
      ]);

      const statusCell = detailRow.getCell(7);
      if (isPresent) {
        statusCell.font = { bold: true, color: { argb: 'FF2E7D32' } };
      } else if (rawStatus === 'review') {
        statusCell.font = { bold: true, color: { argb: 'FFB27A00' } };
      } else {
        statusCell.font = { bold: true, color: { argb: 'FFC62828' } };
      }

      const rollupKey = `${courseCode}:${session.division}:${st.collegeId}`;
      if (!studentRollup.has(rollupKey)) {
        studentRollup.set(rollupKey, {
          courseCode,
          courseName,
          division: session.division,
          collegeId: st.collegeId,
          name: st.name,
          total: 0,
          attended: 0,
          absent: 0,
        });
      }
      const agg = studentRollup.get(rollupKey);
      agg.total += 1;
      if (isPresent) agg.attended += 1;
      else if (rawStatus !== 'review') agg.absent += 1;
    }

    const totalEnrolled = enrolledInDiv.length;
    const pct = totalEnrolled > 0 ? Math.round((presentCount / totalEnrolled) * 100) : 0;

    summarySheet.addRow([
      dt.date,
      dt.time,
      courseCode,
      courseName,
      session.division,
      session.status === 'reviewing' ? 'Needs Finalize' : 'Closed',
      presentCount,
      reviewCount,
      absentCount,
      totalEnrolled,
      `${pct}%`,
    ]);
  }

  // Sheet 3: Student Summary
  const rollupSheet = workbook.addWorksheet('Student Summary', {
    views: [{ state: 'frozen', ySplit: 1 }],
  });
  const rollupHeader = rollupSheet.addRow([
    'Subject Code',
    'Subject Name',
    'Division',
    'USN / College ID',
    'Student Name',
    'Attended',
    'Absent',
    'Total Classes',
    'Attendance %',
  ]);
  styleHeaderRow(rollupHeader);

  const sortedRollup = Array.from(studentRollup.values()).sort((a, b) => {
    const cCmp = a.courseCode.localeCompare(b.courseCode);
    if (cCmp !== 0) return cCmp;
    return a.collegeId.localeCompare(b.collegeId);
  });

  for (const item of sortedRollup) {
    const pct = item.total > 0 ? Math.round((item.attended / item.total) * 100) : 0;
    rollupSheet.addRow([
      item.courseCode,
      item.courseName,
      item.division,
      item.collegeId,
      item.name,
      item.attended,
      item.absent,
      item.total,
      `${pct}%`,
    ]);
  }

  autoFitColumns(summarySheet);
  autoFitColumns(detailSheet);
  autoFitColumns(rollupSheet);

  return Buffer.from(await workbook.xlsx.writeBuffer());
}

module.exports = {
  buildAttendanceWorkbook,
  formatClientDateTime,
};
