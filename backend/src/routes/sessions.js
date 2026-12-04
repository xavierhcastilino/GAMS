const express = require('express');
const router = express.Router();
const crypto = require('crypto');
const mongoose = require('mongoose');
const Session = require('../models/Session');
const Attendance = require('../models/Attendance');
const Course = require('../models/Course');
const User = require('../models/User');
const AuditLog = require('../models/AuditLog');
const { authenticate, requireRole } = require('../middleware/auth');
const { getCurrentToken } = require('../utils/token');
const { warmFaceService } = require('../utils/faceService');
const { buildAttendanceWorkbook, buildExportFilename } = require('../utils/attendanceWorkbook');

/**
 * Build Present / Review / Absent rosters strictly from students explicitly enrolled in the course.
 */
async function buildSessionRoster(session, course) {
  const enrolledIds = (course && Array.isArray(course.studentIds)) ? course.studentIds : [];
  const enrolledStudents = await User.find({
    _id: { $in: enrolledIds },
    role: 'student',
    division: session.division,
  })
    .select('collegeId name email')
    .sort({ collegeId: 1 });

  const attendanceRecords = await Attendance.find({ sessionId: session._id });
  const recordMap = new Map();
  attendanceRecords.forEach((r) => recordMap.set(r.studentId.toString(), r));

  const presentList = [];
  const reviewList = [];
  const absentList = [];

  for (const st of enrolledStudents) {
    const rec = recordMap.get(st._id.toString());
    if (!rec || rec.status === 'absent' || rec.status === 'rejected') {
      absentList.push({
        id: st._id,
        collegeId: st.collegeId,
        name: st.name,
        status: rec ? rec.status : 'absent',
        matchScore: rec ? rec.matchScore : 0.0,
        reviewReason: rec ? rec.reviewReason : null,
      });
    } else if (['present', 'approved', 'manual'].includes(rec.status)) {
      presentList.push({
        id: st._id,
        collegeId: st.collegeId,
        name: st.name,
        status: rec.status,
        matchScore: rec.matchScore,
        reviewReason: rec.reviewReason,
        markedAt: rec.markedAt,
      });
    } else if (rec.status === 'review') {
      reviewList.push({
        id: st._id,
        collegeId: st.collegeId,
        name: st.name,
        status: 'review',
        matchScore: rec.matchScore,
        reviewReason: rec.reviewReason,
        markedAt: rec.markedAt,
      });
    }
  }

  return { enrolledStudents, presentList, reviewList, absentList };
}

/**
 * GET /api/sessions/teacher/courses
 * List subjects assigned to the logged-in teacher.
 */
router.get('/teacher/courses', authenticate, requireRole('teacher', 'admin'), async (req, res) => {
  try {
    const courses = await Course.find({ teacherIds: req.user._id }).sort({ semester: 1, code: 1 });
    const courseIds = courses.map((c) => c._id);

    const sessionCounts = courseIds.length > 0
      ? await Session.aggregate([
          {
            $match: {
              courseId: { $in: courseIds },
              teacherId: req.user._id,
              status: { $in: ['active', 'reviewing', 'closed'] },
            },
          },
          { $group: { _id: '$courseId', count: { $sum: 1 } } },
        ])
      : [];

    const takenMap = new Map();
    for (const row of sessionCounts) {
      takenMap.set(row._id.toString(), row.count);
    }

    const mapped = courses.map((c) => {
      const totalAssigned = Number.isFinite(c.totalAssignedSessions) && c.totalAssignedSessions > 0
        ? c.totalAssignedSessions
        : 40;
      const sessionsTaken = takenMap.get(c._id.toString()) || 0;
      const sessionsRemaining = Math.max(0, totalAssigned - sessionsTaken);
      return {
        _id: c._id,
        code: c.code,
        name: c.name,
        department: c.department,
        semester: c.semester,
        divisions: c.divisions && c.divisions.length > 0 ? c.divisions : ['A'],
        enrolledCount: Array.isArray(c.studentIds) ? c.studentIds.length : 0,
        totalAssignedSessions: totalAssigned,
        sessionsTaken,
        sessionsRemaining,
      };
    });
    res.json({ success: true, courses: mapped });
    if (mapped.length > 0) warmFaceService();
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * GET /api/sessions/teacher/current
 * Resume teacher's active (broadcasting) or reviewing (wrap-up) session if any.
 */
router.get('/teacher/current', authenticate, requireRole('teacher', 'admin'), async (req, res) => {
  try {
    const ongoing = await Session.findOne({
      teacherId: req.user._id,
      status: { $in: ['active', 'reviewing'] },
    })
      .populate('courseId', 'code name semester divisions')
      .sort({ createdAt: -1 });

    res.json({
      success: true,
      session: ongoing || null,
      status: ongoing ? ongoing.status : null,
    });
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * Build UTC [start, end) range for a YYYY-MM-DD calendar date in client's timezone.
 */
function buildDateRange(dateStr, tzOffsetMinutesRaw) {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateStr.trim());
  if (!match) return null;
  const year = parseInt(match[1], 10);
  const month = parseInt(match[2], 10);
  const day = parseInt(match[3], 10);
  if (month < 1 || month > 12 || day < 1 || day > 31) return null;

  const utcMidnight = Date.UTC(year, month - 1, day);
  const probe = new Date(utcMidnight);
  if (probe.getUTCFullYear() !== year || probe.getUTCMonth() !== month - 1 || probe.getUTCDate() !== day) {
    return null;
  }

  let tzOffset = parseInt(tzOffsetMinutesRaw, 10);
  if (Number.isNaN(tzOffset)) tzOffset = 0;
  tzOffset = Math.max(-840, Math.min(840, tzOffset));

  const start = new Date(utcMidnight - tzOffset * 60 * 1000);
  const end = new Date(start.getTime() + 24 * 60 * 60 * 1000);
  return { start, end };
}

/**
 * Build UTC [start, end) range for a YYYY-MM month in client's timezone.
 */
function buildMonthRange(monthStr, tzOffsetMinutesRaw) {
  const match = /^(\d{4})-(\d{2})$/.exec(monthStr.trim());
  if (!match) return null;
  const year = parseInt(match[1], 10);
  const month = parseInt(match[2], 10);
  if (month < 1 || month > 12) return null;

  let tzOffset = parseInt(tzOffsetMinutesRaw, 10);
  if (Number.isNaN(tzOffset)) tzOffset = 0;
  tzOffset = Math.max(-840, Math.min(840, tzOffset));

  const startUtcMidnight = Date.UTC(year, month - 1, 1);
  const endUtcMidnight = Date.UTC(year, month, 1);
  return {
    start: new Date(startUtcMidnight - tzOffset * 60 * 1000),
    end: new Date(endUtcMidnight - tzOffset * 60 * 1000),
  };
}

/**
 * Validates and builds the shared MongoDB query for teacher history & XLSX export.
 * Supports single `date` (YYYY-MM-DD), `month` (YYYY-MM), or `startDate`+`endDate` range.
 */
function buildTeacherHistoryQuery(teacherId, { courseId, division, date, month, startDate, endDate, tzOffsetMinutes }) {
  const query = {
    teacherId,
    status: { $in: ['closed', 'reviewing'] },
  };
  let cleanCourseId = null;
  let cleanDivision = null;
  let filterMode = 'all';
  let cleanDate = null;
  let cleanMonth = null;
  let cleanStartDate = null;
  let cleanEndDate = null;
  let parsedTzOffset = 0;

  if (courseId && courseId.toString().trim()) {
    cleanCourseId = courseId.toString().trim();
    if (!mongoose.Types.ObjectId.isValid(cleanCourseId)) {
      return { error: 'Invalid courseId filter.' };
    }
    query.courseId = new mongoose.Types.ObjectId(cleanCourseId);
  }

  if (division && division.toString().trim() && division.toString().trim().toUpperCase() !== 'ALL') {
    cleanDivision = division.toString().trim().toUpperCase();
    query.division = cleanDivision;
  }

  const rawStart = startDate ? startDate.toString().trim() : '';
  const rawEnd = endDate ? endDate.toString().trim() : '';
  const rawMonth = month ? month.toString().trim() : '';
  const rawDate = date ? date.toString().trim() : '';

  if (rawStart || rawEnd) {
    if (!rawStart || !rawEnd) {
      return { error: 'Both startDate and endDate are required for a date range.' };
    }
    const startRange = buildDateRange(rawStart, tzOffsetMinutes);
    const endRange = buildDateRange(rawEnd, tzOffsetMinutes);
    if (!startRange || !endRange) {
      return { error: 'Invalid date range. Use YYYY-MM-DD for startDate and endDate.' };
    }
    if (startRange.start.getTime() > endRange.start.getTime()) {
      return { error: 'startDate cannot be after endDate.' };
    }
    filterMode = 'range';
    cleanStartDate = rawStart;
    cleanEndDate = rawEnd;
    query.startTime = { $gte: startRange.start, $lt: endRange.end };
  } else if (rawMonth) {
    const monthRange = buildMonthRange(rawMonth, tzOffsetMinutes);
    if (!monthRange) {
      return { error: 'Invalid month filter. Use YYYY-MM.' };
    }
    filterMode = 'month';
    cleanMonth = rawMonth;
    query.startTime = { $gte: monthRange.start, $lt: monthRange.end };
  } else if (rawDate) {
    const range = buildDateRange(rawDate, tzOffsetMinutes);
    if (!range) {
      return { error: 'Invalid date filter. Use YYYY-MM-DD.' };
    }
    filterMode = 'date';
    cleanDate = rawDate;
    query.startTime = { $gte: range.start, $lt: range.end };
  }

  const rawTz = parseInt(tzOffsetMinutes, 10);
  if (!Number.isNaN(rawTz)) {
    parsedTzOffset = Math.max(-840, Math.min(840, rawTz));
  }

  return {
    query,
    cleanCourseId,
    cleanDivision,
    filterMode,
    cleanDate,
    cleanMonth,
    cleanStartDate,
    cleanEndDate,
    parsedTzOffset,
  };
}

/**
 * GET /api/sessions/teacher/history
 * Filtered list of past sessions for the teacher (search by subject, division, and date).
 */
router.get('/teacher/history', authenticate, requireRole('teacher', 'admin'), async (req, res) => {
  try {
    const built = buildTeacherHistoryQuery(req.user._id, req.query);
    if (built.error) {
      return res.status(400).json({ success: false, message: built.error });
    }
    const { query } = built;

    const sessions = await Session.find(query)
      .populate('courseId', 'code name department semester studentIds')
      .sort({ startTime: -1 })
      .limit(60);

    if (sessions.length === 0) {
      return res.json({ success: true, sessions: [] });
    }

    const sessionIds = sessions.map((s) => s._id);
    const allStudentIds = [];
    const seenStudentId = new Set();
    for (const s of sessions) {
      const ids = (s.courseId && Array.isArray(s.courseId.studentIds)) ? s.courseId.studentIds : [];
      for (const sid of ids) {
        const key = sid.toString();
        if (!seenStudentId.has(key)) {
          seenStudentId.add(key);
          allStudentIds.push(sid);
        }
      }
    }

    const [enrolledUsers, attendanceCounts] = await Promise.all([
      allStudentIds.length > 0
        ? User.find({ _id: { $in: allStudentIds }, role: 'student' }).select('_id division')
        : [],
      Attendance.aggregate([
        { $match: { sessionId: { $in: sessionIds } } },
        { $group: { _id: { sessionId: '$sessionId', status: '$status' }, count: { $sum: 1 } } },
      ]),
    ]);

    const studentDivisionMap = new Map();
    for (const u of enrolledUsers) {
      studentDivisionMap.set(u._id.toString(), u.division || 'A');
    }

    const countsBySession = new Map();
    for (const row of attendanceCounts) {
      const sid = row._id.sessionId.toString();
      if (!countsBySession.has(sid)) {
        countsBySession.set(sid, { present: 0, review: 0, absent: 0 });
      }
      const bucket = countsBySession.get(sid);
      const st = row._id.status;
      if (['present', 'approved', 'manual'].includes(st)) {
        bucket.present += row.count;
      } else if (st === 'review') {
        bucket.review += row.count;
      } else if (['absent', 'rejected'].includes(st)) {
        bucket.absent += row.count;
      }
    }

    const history = sessions.map((s) => {
      const course = s.courseId;
      const sid = s._id.toString();
      const counts = countsBySession.get(sid) || { present: 0, review: 0, absent: 0 };

      let enrolledInDivCount = 0;
      if (course && Array.isArray(course.studentIds)) {
        for (const stId of course.studentIds) {
          if (studentDivisionMap.get(stId.toString()) === s.division) {
            enrolledInDivCount++;
          }
        }
      }

      const absentCount = Math.max(0, enrolledInDivCount - counts.present - counts.review);
      return {
        id: s._id,
        course: course
          ? {
              _id: course._id,
              code: course.code,
              name: course.name,
              department: course.department || 'CSE',
              semester: course.semester,
            }
          : null,
        semester: s.semester,
        division: s.division,
        period: s.period,
        status: s.status,
        startTime: s.startTime,
        endTime: s.endTime,
        presentCount: counts.present,
        reviewCount: counts.review,
        absentCount,
        totalCount: enrolledInDivCount,
      };
    });

    res.json({ success: true, sessions: history });
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * GET /api/sessions/teacher/history/export
 * Generates and downloads an XLSX workbook matching the teacher's active filters.
 */
router.get('/teacher/history/export', authenticate, requireRole('teacher', 'admin'), async (req, res) => {
  try {
    const built = buildTeacherHistoryQuery(req.user._id, req.query);
    if (built.error) {
      return res.status(400).json({ success: false, message: built.error });
    }
    const {
      query,
      cleanCourseId,
      cleanDivision,
      filterMode,
      cleanDate,
      cleanMonth,
      cleanStartDate,
      cleanEndDate,
      parsedTzOffset,
    } = built;

    const sessions = await Session.find(query)
      .populate('courseId', 'code name department semester studentIds')
      .sort({ startTime: -1 })
      .limit(200)
      .lean();

    if (sessions.length === 0) {
      return res.status(404).json({
        success: false,
        code: 'NO_MATCHING_SESSIONS',
        message: 'No matching past classes found for the selected filters.',
      });
    }

    const sessionIds = sessions.map((s) => s._id);
    const allStudentIds = [];
    const seenStudentId = new Set();
    for (const s of sessions) {
      const ids = (s.courseId && Array.isArray(s.courseId.studentIds)) ? s.courseId.studentIds : [];
      for (const sid of ids) {
        const key = sid.toString();
        if (!seenStudentId.has(key)) {
          seenStudentId.add(key);
          allStudentIds.push(sid);
        }
      }
    }

    const [enrolledUsers, attendanceRecords] = await Promise.all([
      allStudentIds.length > 0
        ? User.find({ _id: { $in: allStudentIds }, role: 'student' })
            .select('_id collegeId name division')
            .sort({ collegeId: 1 })
            .lean()
        : [],
      Attendance.find({ sessionId: { $in: sessionIds } })
        .select('sessionId studentId status matchScore reviewReason markedAt')
        .lean(),
    ]);

    const subjectLabel = cleanCourseId
      ? (sessions.find((s) => s.courseId)?.courseId?.code || 'Subject')
      : 'All Subjects';
    const divisionLabel = cleanDivision ? `Div ${cleanDivision}` : 'All Divs';

    const buffer = await buildAttendanceWorkbook({
      sessions,
      enrolledUsers,
      attendanceRecords,
      teacherName: req.user.name,
      filterMode,
      date: cleanDate,
      month: cleanMonth,
      startDate: cleanStartDate,
      endDate: cleanEndDate,
      tzOffsetMinutes: parsedTzOffset,
    });

    const safeFilename = buildExportFilename({
      subjectLabel,
      divisionLabel,
      filterMode,
      date: cleanDate,
      month: cleanMonth,
      startDate: cleanStartDate,
      endDate: cleanEndDate,
      sessions,
      tzOffsetMinutes: parsedTzOffset,
    });
    res.setHeader(
      'Content-Type',
      'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
    );
    res.setHeader('Content-Disposition', `attachment; filename="${safeFilename}"`);
    res.setHeader('Cache-Control', 'no-store');
    res.send(buffer);
  } catch (err) {
    console.error('History export error:', err);
    res.status(500).json({ success: false, message: 'Failed to generate XLSX export.' });
  }
});

/**
 * POST /api/sessions/start
 * Teacher starts a new ultrasonic attendance session (FR-4).
 */
router.post('/start', authenticate, requireRole('teacher', 'admin'), async (req, res) => {
  try {
    const {
      courseId,
      division = 'A',
      period = 1,
      durationSeconds = 120,
      windowSeconds = parseInt(process.env.HMAC_ROTATION_SECONDS || '20', 10),
    } = req.body;

    if (!courseId) {
      return res.status(400).json({ success: false, message: 'courseId is required.' });
    }

    const course = await Course.findById(courseId);
    if (!course) {
      return res.status(404).json({ success: false, message: 'Course not found.' });
    }

    if (
      req.user.role !== 'admin' &&
      !course.teacherIds.some((tid) => tid.toString() === req.user._id.toString())
    ) {
      return res.status(403).json({ success: false, message: 'You are not assigned to this subject.' });
    }

    const secretKey = crypto.randomBytes(32).toString('hex');
    const cleanDiv = division.toString().trim().toUpperCase() || 'A';
    const allowedDivisions = Array.isArray(course.divisions) && course.divisions.length > 0
      ? course.divisions.map((d) => d.toString().trim().toUpperCase())
      : ['A'];
    if (!allowedDivisions.includes(cleanDiv)) {
      return res.status(400).json({
        success: false,
        message: `Division ${cleanDiv} is not configured for ${course.code} (allowed: ${allowedDivisions.join(', ')}).`,
      });
    }

    const totalAssigned = Number.isFinite(course.totalAssignedSessions) && course.totalAssignedSessions > 0
      ? course.totalAssignedSessions
      : 40;
    const takenCount = await Session.countDocuments({
      courseId: course._id,
      teacherId: req.user._id,
      status: { $in: ['active', 'reviewing', 'closed'] },
    });
    if (takenCount >= totalAssigned) {
      return res.status(400).json({
        success: false,
        code: 'SESSION_LIMIT_REACHED',
        message: `All ${totalAssigned} assigned sessions for ${course.code} have already been completed.`,
      });
    }

    // Move any lingering active session of this teacher to reviewing so nothing stays orphaned
    await Session.updateMany(
      { teacherId: req.user._id, status: 'active' },
      { status: 'reviewing' }
    );

    const cleanPeriod = parseInt(period, 10) || 1;
    const cleanDuration = parseInt(durationSeconds, 10) || 120;
    const cleanWindow = parseInt(windowSeconds, 10) || 20;

    const session = await Session.create({
      courseId: course._id,
      teacherId: req.user._id,
      semester: course.semester,
      division: cleanDiv,
      period: cleanPeriod,
      durationSeconds: cleanDuration,
      secretKeyEncrypted: secretKey,
      windowSeconds: cleanWindow,
      status: 'active',
    });

    const tokenInfo = getCurrentToken(session._id, secretKey, session.windowSeconds);

    await AuditLog.create({
      actorId: req.user._id,
      action: 'SESSION_STARTED',
      targetId: session._id.toString(),
      details: { courseId: course._id, code: course.code, semester: course.semester, division: cleanDiv, period: cleanPeriod },
    });

    res.json({
      success: true,
      message: 'Session started successfully.',
      session: {
        id: session._id,
        courseId: session.courseId,
        semester: session.semester,
        division: session.division,
        period: session.period,
        durationSeconds: session.durationSeconds,
        startTime: session.startTime,
        status: session.status,
        windowSeconds: session.windowSeconds,
      },
      currentToken: tokenInfo.token,
      remainingSeconds: tokenInfo.remainingSeconds,
    });
    warmFaceService();
  } catch (err) {
    console.error('Session start error:', err);
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * POST /api/sessions/:id/stop-broadcast
 * Stops ultrasonic reception when timer hits 00:00 (or teacher stops early),
 * entering 'reviewing' state so teacher can do manual overrides before clicking OK/Finalize.
 */
router.post('/:id/stop-broadcast', authenticate, requireRole('teacher', 'admin'), async (req, res) => {
  try {
    const session = await Session.findById(req.params.id);
    if (!session) {
      return res.status(404).json({ success: false, message: 'Session not found.' });
    }

    if (session.status === 'active') {
      session.status = 'reviewing';
      await session.save();
    }

    res.json({
      success: true,
      status: session.status,
      message: 'Broadcast stopped. Review queue and absentee list ready.',
    });
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * GET /api/sessions/:id/live
 * Real-time stats, rotating token (while active), and enrolled student roster (Teacher/Admin only).
 */
router.get('/:id/live', authenticate, requireRole('teacher', 'admin'), async (req, res) => {
  try {
    const session = await Session.findById(req.params.id).populate(
      'courseId',
      'code name department semester studentIds'
    );
    if (!session) {
      return res.status(404).json({ success: false, message: 'Session not found.' });
    }
    if (req.user.role !== 'admin' && session.teacherId.toString() !== req.user._id.toString()) {
      return res.status(403).json({ success: false, message: 'Forbidden: you do not own this session.' });
    }

    const tokenInfo =
      session.status === 'active'
        ? getCurrentToken(session._id, session.secretKeyEncrypted, session.windowSeconds)
        : null;

    const roster = await buildSessionRoster(session, session.courseId);

    res.json({
      success: true,
      session: {
        id: session._id,
        course: session.courseId
          ? {
              _id: session.courseId._id,
              code: session.courseId.code,
              name: session.courseId.name,
              department: session.courseId.department,
              semester: session.courseId.semester,
            }
          : null,
        semester: session.semester,
        division: session.division,
        period: session.period,
        durationSeconds: session.durationSeconds,
        status: session.status,
        startTime: session.startTime,
        endTime: session.endTime,
      },
      currentToken: tokenInfo ? tokenInfo.token : null,
      remainingSeconds: tokenInfo ? tokenInfo.remainingSeconds : 0,
      stats: {
        presentCount: roster.presentList.length,
        reviewCount: roster.reviewList.length,
        absentCount: roster.absentList.length,
        totalCount: roster.enrolledStudents.length,
      },
      presentList: roster.presentList,
      reviewList: roster.reviewList,
      absentList: roster.absentList,
    });
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * GET /api/sessions/student/dashboard
 * Student sees their semester, enrolled subjects, attendance %, and any live class for those subjects.
 */
router.get('/student/dashboard', authenticate, requireRole('student'), async (req, res) => {
  try {
    const student = req.user;
    const semester = student.semester || 7;
    const division = student.division || 'A';

    // Explicit enrollment only: courses in student's semester where studentIds includes student._id
    const enrolledCourses = await Course.find({
      semester,
      studentIds: student._id,
    })
      .select('_id code name department semester')
      .sort({ code: 1 })
      .lean();

    if (enrolledCourses.length === 0) {
      return res.json({ success: true, semester, division, courses: [] });
    }

    const courseIds = enrolledCourses.map((c) => c._id);

    const [activeSessions, pastSessions] = await Promise.all([
      Session.find({
        courseId: { $in: courseIds },
        division,
        status: 'active',
      })
        .sort({ startTime: -1 })
        .select('_id courseId division period startTime windowSeconds')
        .lean(),
      Session.find({
        courseId: { $in: courseIds },
        division,
        status: { $in: ['closed', 'reviewing'] },
      })
        .sort({ startTime: -1 })
        .select('_id courseId startTime status')
        .lean(),
    ]);

    const activeByCourse = new Map();
    for (const s of activeSessions) {
      const cid = s.courseId.toString();
      if (!activeByCourse.has(cid)) {
        activeByCourse.set(cid, s);
      }
    }

    const pastByCourse = new Map();
    for (const s of pastSessions) {
      const cid = s.courseId.toString();
      if (!pastByCourse.has(cid)) {
        pastByCourse.set(cid, []);
      }
      pastByCourse.get(cid).push(s);
    }

    const allRelevantSessionIds = [
      ...activeSessions.map((s) => s._id),
      ...pastSessions.map((s) => s._id),
    ];

    const attendanceRecords = allRelevantSessionIds.length > 0
      ? await Attendance.find({
          sessionId: { $in: allRelevantSessionIds },
          studentId: student._id,
        })
          .select('sessionId status')
          .lean()
      : [];

    const attendanceBySession = new Map();
    for (const rec of attendanceRecords) {
      attendanceBySession.set(rec.sessionId.toString(), rec);
    }

    const coursesData = enrolledCourses.map((course) => {
      const cid = course._id.toString();
      const active = activeByCourse.get(cid) || null;
      const courseMeta = {
        _id: course._id,
        code: course.code,
        name: course.name,
        department: course.department,
        semester: course.semester,
      };

      let activeSessionDto = null;
      let alreadyMarked = false;
      let attendanceStatus = null;

      if (active) {
        const existingRec = attendanceBySession.get(active._id.toString());
        alreadyMarked = !!existingRec;
        attendanceStatus = existingRec ? existingRec.status : null;
        activeSessionDto = {
          id: active._id,
          course: courseMeta,
          division: active.division,
          period: active.period,
          startTime: active.startTime,
          windowSeconds: active.windowSeconds,
        };
      }

      const coursePast = pastByCourse.get(cid) || [];
      let attendedClasses = 0;
      let latestSession = null;

      if (coursePast.length > 0) {
        for (const ps of coursePast) {
          const rec = attendanceBySession.get(ps._id.toString());
          if (rec && ['present', 'approved', 'manual'].includes(rec.status)) {
            attendedClasses++;
          }
        }
        const latest = coursePast[0];
        const latestRec = attendanceBySession.get(latest._id.toString());
        latestSession = {
          sessionId: latest._id,
          date: latest.startTime,
          status: latestRec ? latestRec.status : (latest.status === 'closed' ? 'absent' : 'pending'),
        };
      }

      const totalClasses = coursePast.length;
      const percentage = totalClasses > 0 ? Math.round((attendedClasses / totalClasses) * 100) : 0;

      return {
        course: courseMeta,
        totalClasses,
        attendedClasses,
        percentage,
        activeSession: activeSessionDto,
        alreadyMarked,
        attendanceStatus,
        latestSession,
      };
    });

    res.json({
      success: true,
      semester,
      division,
      courses: coursesData,
    });
    if (coursesData.some((c) => c.activeSession)) {
      warmFaceService();
    }
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * POST /api/sessions/:id/close
 * Teacher clicks OK / Finalize Class (FR-10). Seals remaining enrolled students as 'absent' and wipes temp selfies.
 */
router.post('/:id/close', authenticate, requireRole('teacher', 'admin'), async (req, res) => {
  try {
    const session = await Session.findById(req.params.id).populate('courseId', 'studentIds');
    if (!session) {
      return res.status(404).json({ success: false, message: 'Session not found.' });
    }
    if (req.user.role !== 'admin' && session.teacherId.toString() !== req.user._id.toString()) {
      return res.status(403).json({ success: false, message: 'Forbidden: you do not own this session.' });
    }

    const pendingReviews = await Attendance.countDocuments({
      sessionId: session._id,
      status: 'review',
    });
    if (pendingReviews > 0) {
      return res.status(400).json({
        success: false,
        code: 'REVIEWS_PENDING',
        message: `Please approve or reject ${pendingReviews} pending selfie(s) in the Review Queue before finalizing.`,
      });
    }

    session.status = 'closed';
    session.endTime = session.endTime || new Date();
    await session.save();

    const enrolledIds = (session.courseId && Array.isArray(session.courseId.studentIds))
      ? session.courseId.studentIds
      : [];

    const enrolledStudents = await User.find({
      _id: { $in: enrolledIds },
      role: 'student',
      division: session.division,
    });

    const attendedStudentIds = new Set(
      (await Attendance.find({ sessionId: session._id }).select('studentId')).map((a) =>
        a.studentId.toString()
      )
    );

    const absentRecords = [];
    for (const st of enrolledStudents) {
      if (!attendedStudentIds.has(st._id.toString())) {
        absentRecords.push({
          sessionId: session._id,
          studentId: st._id,
          status: 'absent',
          matchScore: 0.0,
        });
      }
    }

    if (absentRecords.length > 0) {
      await Attendance.insertMany(absentRecords, { ordered: false });
    }

    // Privacy (DPDP Act 2023): Delete temporary selfies from review queue
    await Attendance.updateMany(
      { sessionId: session._id },
      { $unset: { selfieBase64: '' } }
    );

    await AuditLog.create({
      actorId: req.user._id,
      action: 'SESSION_CLOSED',
      targetId: session._id.toString(),
      details: { absenteesMarked: absentRecords.length },
    });

    res.json({
      success: true,
      message: 'Session finalized and attendance saved.',
      absenteesMarked: absentRecords.length,
    });
  } catch (err) {
    console.error('Session close error:', err);
    res.status(500).json({ success: false, message: err.message });
  }
});

module.exports = router;
