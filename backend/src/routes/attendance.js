const express = require('express');
const router = express.Router();
const multer = require('multer');
const axios = require('axios');
const Session = require('../models/Session');
const Course = require('../models/Course');
const Attendance = require('../models/Attendance');
const User = require('../models/User');
const AuditLog = require('../models/AuditLog');
const { authenticate, requireRole, createRateLimiter } = require('../middleware/auth');
const { verifyToken } = require('../utils/token');

const markLimiter = createRateLimiter({
  windowMs: 5 * 60 * 1000,
  max: 30,
  message: 'Too many attendance attempts. Please wait a moment.',
});

// Multer memory storage for in-memory selfie processing (no disk persistence)
const upload = multer({
  storage: multer.memoryStorage(),
  limits: { fileSize: 5 * 1024 * 1024 },
});

const MATCH_THRESHOLD = parseFloat(process.env.MATCH_THRESHOLD || '0.363');
let rawFaceUrl = process.env.FACE_SERVICE_URL || 'http://127.0.0.1:8000';
if (!rawFaceUrl.startsWith('http://') && !rawFaceUrl.startsWith('https://')) {
  rawFaceUrl = `http://${rawFaceUrl}`;
}
const FACE_SERVICE_URL = rawFaceUrl;

/**
 * POST /api/attendance/mark
 * Mark attendance with decoded ultrasonic token and live selfie (FR-8, FR-9).
 */
router.post('/mark', authenticate, requireRole('student'), markLimiter, upload.single('selfie'), async (req, res) => {
  try {
    const student = req.user;
    const { sessionId, token, deviceId, selfieBase64: bodySelfieBase64 } = req.body;

    if (!sessionId || !token) {
      return res.status(400).json({
        success: false,
        message: 'sessionId and ultrasonic token are required.',
      });
    }

    // 1. Verify Active Session (must be broadcasting)
    const session = await Session.findById(sessionId);
    if (!session || session.status !== 'active') {
      return res.status(400).json({
        success: false,
        code: 'SESSION_INACTIVE',
        message: 'This class broadcast has ended or is no longer active.',
      });
    }

    // 2. Verify Explicit Subject Enrollment + Division
    const course = await Course.findById(session.courseId);
    const isEnrolled =
      course &&
      course.studentIds.some((id) => id.toString() === student._id.toString()) &&
      student.division === session.division;

    if (!isEnrolled) {
      return res.status(403).json({
        success: false,
        code: 'NOT_ENROLLED',
        message: 'You are not enrolled in this subject/division.',
      });
    }

    // 3. Verify Bound Device (FR-2, FR-8)
    if (student.boundDeviceId && deviceId && student.boundDeviceId !== deviceId) {
      return res.status(403).json({
        success: false,
        code: 'DEVICE_UNBOUND',
        message: 'Attendance submission from an unbound device was rejected.',
      });
    }

    // 4. Verify Rotating Ultrasonic HMAC Token (FR-5, FR-8)
    const isTokenValid = verifyToken(
      session._id,
      session.secretKeyEncrypted,
      token,
      session.windowSeconds
    );

    if (!isTokenValid) {
      return res.status(400).json({
        success: false,
        code: 'TOKEN_INVALID',
        message: 'Invalid or expired ultrasonic token. Stay in class and try again.',
      });
    }

    // 5. Verify Single Record Per Student Per Session (FR-8)
    const existing = await Attendance.findOne({
      sessionId: session._id,
      studentId: student._id,
    });
    if (existing) {
      return res.status(409).json({
        success: false,
        code: 'ALREADY_MARKED',
        message: `Attendance already recorded with status: ${existing.status}.`,
        status: existing.status,
      });
    }

    // Extract selfie base64
    let selfieBase64 = null;
    if (req.file) {
      selfieBase64 = req.file.buffer.toString('base64');
    } else if (bodySelfieBase64) {
      selfieBase64 = bodySelfieBase64.replace(/^data:image\/\w+;base64,/, '');
    } else {
      return res.status(400).json({
        success: false,
        message: 'Live camera selfie is required.',
      });
    }

    // 6. Face Service Verification (FR-9: low score OR service error routes to teacher review queue)
    let matchScore = 0.0;
    let isPresent = false;
    let reviewReason = null;

    if (!Array.isArray(student.faceEmbedding) || student.faceEmbedding.length === 0) {
      reviewReason = 'No enrolled reference face on file — queued for teacher review';
    } else {
      try {
        const compareRes = await axios.post(
          `${FACE_SERVICE_URL}/compare-face`,
          {
            enrolledEmbedding: student.faceEmbedding,
            imageBufferBase64: selfieBase64,
            threshold: MATCH_THRESHOLD,
          },
          { timeout: 45000 }
        );

        if (compareRes.data && typeof compareRes.data.similarity === 'number') {
          matchScore = compareRes.data.similarity;
          isPresent = Boolean(compareRes.data.isMatch);
          if (!isPresent) {
            reviewReason = compareRes.data.faceDetected === false
              ? 'No clear face detected in selfie — queued for review'
              : `Low face match (${(matchScore * 100).toFixed(1)}% < ${(MATCH_THRESHOLD * 100).toFixed(0)}%)`;
          }
        } else {
          reviewReason = 'Unexpected Face AI response — queued for review';
        }
      } catch (err) {
        console.error('[FaceService] Comparison failed, routing to review queue:', err.message);
        reviewReason = 'Face AI unavailable — queued for teacher review';
      }
    }

    const finalStatus = isPresent ? 'present' : 'review';

    const attendanceRecord = await Attendance.create({
      sessionId: session._id,
      studentId: student._id,
      status: finalStatus,
      matchScore: parseFloat(matchScore.toFixed(3)),
      deviceId: deviceId || student.boundDeviceId,
      selfieBase64: isPresent ? null : selfieBase64,
      reviewReason,
    });

    await AuditLog.create({
      actorId: student._id,
      action: isPresent ? 'ATTENDANCE_PRESENT' : 'ATTENDANCE_FLAGGED_REVIEW',
      targetId: attendanceRecord._id.toString(),
      details: {
        sessionId: session._id,
        matchScore: attendanceRecord.matchScore,
        status: finalStatus,
      },
    });

    res.json({
      success: true,
      status: finalStatus,
      matchScore: attendanceRecord.matchScore,
      message: isPresent
        ? 'Proximity and face verified. Marked present!'
        : 'Queued for teacher review.',
    });
  } catch (err) {
    if (err.code === 11000) {
      return res.status(409).json({
        success: false,
        code: 'ALREADY_MARKED',
        message: 'Attendance already submitted for this session.',
      });
    }
    console.error('Attendance mark error:', err);
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * GET /api/attendance/sessions/:id/review
 * Teacher gets list of flagged selfies in review queue (FR-10).
 */
router.get('/sessions/:id/review', authenticate, requireRole('teacher', 'admin'), async (req, res) => {
  try {
    const list = await Attendance.find({
      sessionId: req.params.id,
      status: 'review',
    }).populate('studentId', 'collegeId name referencePhotoBase64');

    const mapped = list
      .filter((item) => item.studentId)
      .map((item) => ({
        attendanceId: item._id,
        student: {
          id: item.studentId._id,
          collegeId: item.studentId.collegeId,
          name: item.studentId.name,
          referencePhotoBase64: item.studentId.referencePhotoBase64,
        },
        matchScore: item.matchScore,
        reviewReason: item.reviewReason,
        selfieBase64: item.selfieBase64,
        markedAt: item.markedAt,
      }));

    res.json({ success: true, reviews: mapped });
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * PATCH /api/attendance/:id/review
 * Teacher approves or rejects flagged attendance (FR-10).
 */
router.patch('/:id/review', authenticate, requireRole('teacher', 'admin'), async (req, res) => {
  try {
    const { decision, note } = req.body;

    if (!['approved', 'rejected'].includes(decision)) {
      return res.status(400).json({ success: false, message: 'Decision must be approved or rejected.' });
    }

    const attendance = await Attendance.findById(req.params.id);
    if (!attendance) {
      return res.status(404).json({ success: false, message: 'Attendance record not found.' });
    }

    attendance.status = decision;
    attendance.reviewedBy = req.user._id;
    attendance.reviewNote = note || `Teacher manual ${decision}`;
    attendance.selfieBase64 = null;
    await attendance.save();

    await AuditLog.create({
      actorId: req.user._id,
      action: `ATTENDANCE_REVIEW_${decision.toUpperCase()}`,
      targetId: attendance._id.toString(),
      details: { note },
    });

    res.json({
      success: true,
      message: `Student attendance marked as ${decision}.`,
      status: decision,
    });
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * POST /api/attendance/manual
 * Teacher manually marks or updates a student's status ('manual' or 'absent') during wrap-up or later edits.
 */
router.post('/manual', authenticate, requireRole('teacher', 'admin'), async (req, res) => {
  try {
    const { sessionId, collegeId, status = 'manual', reason } = req.body;

    if (!sessionId || !collegeId) {
      return res.status(400).json({ success: false, message: 'sessionId and collegeId are required.' });
    }
    if (!['manual', 'absent'].includes(status)) {
      return res.status(400).json({ success: false, message: 'Status must be manual or absent.' });
    }

    const session = await Session.findById(sessionId);
    if (!session) {
      return res.status(404).json({ success: false, message: 'Session not found.' });
    }

    const cleanCollegeId = collegeId.toString().trim().toUpperCase();
    const student = await User.findOne({ collegeId: cleanCollegeId, role: 'student' });
    if (!student) {
      return res.status(404).json({ success: false, message: `Student ${collegeId} not found.` });
    }

    const defaultReason =
      status === 'manual' ? 'Teacher manual override' : 'Marked absent by teacher';

    let record = await Attendance.findOne({ sessionId, studentId: student._id });
    if (record) {
      record.status = status;
      record.reviewReason = reason || defaultReason;
      record.reviewedBy = req.user._id;
      record.selfieBase64 = null;
      record.markedAt = new Date();
      await record.save();
    } else {
      record = await Attendance.create({
        sessionId,
        studentId: student._id,
        status,
        reviewReason: reason || defaultReason,
        reviewedBy: req.user._id,
        matchScore: status === 'manual' ? 1.0 : 0.0,
        markedAt: new Date(),
      });
    }

    await AuditLog.create({
      actorId: req.user._id,
      action: status === 'manual' ? 'ATTENDANCE_MANUAL_ADD' : 'ATTENDANCE_MANUAL_ABSENT',
      targetId: record._id.toString(),
      details: { sessionId, collegeId: cleanCollegeId, status, reason: record.reviewReason },
    });

    res.json({
      success: true,
      message:
        status === 'manual'
          ? `${student.name} (${student.collegeId}) marked present.`
          : `${student.name} (${student.collegeId}) marked absent.`,
      record,
    });
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * GET /api/attendance/course/:courseId/history
 * Student views session-by-session history for one enrolled subject.
 */
router.get('/course/:courseId/history', authenticate, requireRole('student'), async (req, res) => {
  try {
    const student = req.user;
    const course = await Course.findById(req.params.courseId);

    if (!course || !course.studentIds.some((id) => id.toString() === student._id.toString())) {
      return res.status(403).json({ success: false, message: 'Not enrolled in this subject.' });
    }

    const sessions = await Session.find({
      courseId: course._id,
      division: student.division || 'A',
      status: { $in: ['active', 'closed', 'reviewing'] },
    })
      .sort({ startTime: -1 })
      .limit(50);

    const sessionIds = sessions.map((s) => s._id);
    const records = await Attendance.find({
      sessionId: { $in: sessionIds },
      studentId: student._id,
    });

    const recordMap = new Map();
    records.forEach((r) => recordMap.set(r.sessionId.toString(), r));

    // Include active sessions only if the student already submitted a record for them
    const history = sessions
      .filter((s) => s.status !== 'active' || recordMap.has(s._id.toString()))
      .map((s) => {
        const rec = recordMap.get(s._id.toString());
        return {
          sessionId: s._id,
          period: s.period,
          date: s.startTime,
          status: rec ? rec.status : (s.status === 'closed' ? 'absent' : 'pending'),
          matchScore: rec ? rec.matchScore : 0.0,
          reviewReason: rec ? rec.reviewReason : null,
        };
      });

    res.json({
      success: true,
      course: {
        _id: course._id,
        code: course.code,
        name: course.name,
        semester: course.semester,
      },
      history,
    });
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * GET /api/attendance/history
 * General recent attendance records for the logged-in student.
 */
router.get('/history', authenticate, async (req, res) => {
  try {
    const records = await Attendance.find({ studentId: req.user._id })
      .populate({
        path: 'sessionId',
        populate: { path: 'courseId', select: 'code name semester' },
      })
      .sort({ markedAt: -1 })
      .limit(50);

    res.json({ success: true, history: records });
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

module.exports = router;
