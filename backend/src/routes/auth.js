const express = require('express');
const router = express.Router();
const bcrypt = require('bcryptjs');
const jwt = require('jsonwebtoken');
const User = require('../models/User');
const Course = require('../models/Course');
const AuditLog = require('../models/AuditLog');
const { authenticate, getJwtSecret, createRateLimiter } = require('../middleware/auth');
const { warmFaceService } = require('../utils/faceService');

const loginLimiter = createRateLimiter({
  windowMs: 5 * 60 * 1000,
  max: 25,
  message: 'Too many login attempts. Please wait a few minutes and try again.',
});

const authActionLimiter = createRateLimiter({
  windowMs: 5 * 60 * 1000,
  max: 15,
  message: 'Too many requests. Please wait a few minutes and try again.',
});

function formatUserResponse(user) {
  return {
    id: user._id,
    collegeId: user.collegeId,
    name: user.name,
    email: user.email,
    role: user.role,
    department: user.department,
    semester: user.semester || 7,
    division: user.division,
    boundDeviceId: user.boundDeviceId,
    hasFaceEnrolled: Array.isArray(user.faceEmbedding) && user.faceEmbedding.length > 0,
  };
}

/**
 * GET /api/auth/courses
 * Public list of subjects (for registration subject selection).
 */
router.get('/courses', async (req, res) => {
  try {
    const semester = parseInt(req.query.semester, 10) || 7;
    const courses = await Course.find({ semester })
      .select('_id code name department semester divisions totalAssignedSessions')
      .sort({ code: 1 });
    res.json({ success: true, courses });
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * POST /api/auth/register
 * Register a new Student or Teacher account and link selected subjects.
 */
router.post('/register', authActionLimiter, async (req, res) => {
  try {
    const {
      name,
      collegeId,
      email,
      password,
      role = 'student',
      semester = 7,
      division = 'A',
      courseIds = [],
      deviceId,
    } = req.body;

    if (!name || !collegeId || !email || !password) {
      return res.status(400).json({
        success: false,
        message: 'Name, ID, email, and password are required.',
      });
    }

    const cleanName = name.toString().trim();
    const cleanId = collegeId.toString().trim().toUpperCase();
    const cleanEmail = email.toString().trim().toLowerCase();
    const cleanRole = role.toString().trim().toLowerCase();
    const cleanSem = parseInt(semester, 10) || 7;
    const cleanDiv = division.toString().trim().toUpperCase() || 'A';

    if (!['student', 'teacher'].includes(cleanRole)) {
      return res.status(400).json({
        success: false,
        message: 'Registration is only permitted for student or teacher roles.',
      });
    }

    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(cleanEmail)) {
      return res.status(400).json({
        success: false,
        message: 'Please enter a valid email address.',
      });
    }

    if (password.toString().length < 6) {
      return res.status(400).json({
        success: false,
        message: 'Password must be at least 6 characters.',
      });
    }

    const existing = await User.findOne({
      $or: [{ collegeId: cleanId }, { email: cleanEmail }],
    });
    if (existing) {
      return res.status(409).json({
        success: false,
        message: 'An account with this ID or email already exists.',
      });
    }

    const passwordHash = await bcrypt.hash(password.toString(), 10);

    const user = await User.create({
      collegeId: cleanId,
      name: cleanName,
      email: cleanEmail,
      passwordHash,
      role: cleanRole,
      department: 'CSE',
      semester: cleanSem,
      division: cleanDiv,
      boundDeviceId: cleanRole === 'student' && deviceId ? deviceId : null,
      faceEmbedding: [],
    });

    if (Array.isArray(courseIds) && courseIds.length > 0) {
      const updateField = cleanRole === 'teacher' ? 'teacherIds' : 'studentIds';
      await Course.updateMany(
        { _id: { $in: courseIds }, semester: cleanSem },
        { $addToSet: { [updateField]: user._id } }
      );
    }

    await AuditLog.create({
      actorId: user._id,
      action: 'USER_REGISTERED',
      targetId: user._id.toString(),
      details: { collegeId: cleanId, role: cleanRole, semester: cleanSem, division: cleanDiv },
    });

    const token = jwt.sign(
      { id: user._id, role: user.role, collegeId: user.collegeId },
      getJwtSecret(),
      { expiresIn: process.env.JWT_EXPIRES_IN || '7d' }
    );

    res.status(201).json({
      success: true,
      message: 'Account created successfully.',
      token,
      user: formatUserResponse(user),
    });
    warmFaceService();
  } catch (err) {
    if (err.code === 11000) {
      return res.status(409).json({
        success: false,
        message: 'An account with this ID or email already exists.',
      });
    }
    console.error('Register error:', err);
    res.status(500).json({ success: false, message: 'Server error during registration.' });
  }
});

/**
 * POST /api/auth/login
 * Login with college ID and password.
 */
router.post('/login', loginLimiter, async (req, res) => {
  try {
    const { collegeId, password, deviceId } = req.body;

    if (!collegeId || !password) {
      return res.status(400).json({ success: false, message: 'collegeId and password are required.' });
    }

    const identifier = collegeId.trim();
    const loginFilter = identifier.includes('@')
      ? { email: identifier.toLowerCase() }
      : { collegeId: identifier.toUpperCase() };
    const user = await User.findOne(loginFilter).select('-referencePhotoBase64');
    if (!user) {
      return res.status(401).json({ success: false, message: 'Invalid credentials.' });
    }

    const isMatch = await bcrypt.compare(password, user.passwordHash);
    if (!isMatch) {
      return res.status(401).json({ success: false, message: 'Invalid credentials.' });
    }

    // Enforce single device binding for students (FR-2)
    if (user.role === 'student' && deviceId) {
      if (!user.boundDeviceId) {
        console.log(`[Auth] Binding device for ${user.collegeId}: ${deviceId}`);
        user.boundDeviceId = deviceId;
        await user.save();
        await AuditLog.create({
          actorId: user._id,
          action: 'DEVICE_BOUND',
          targetId: deviceId,
          details: { collegeId: user.collegeId },
        });
      } else if (user.boundDeviceId !== deviceId) {
        return res.status(403).json({
          success: false,
          code: 'DEVICE_MISMATCH',
          message: 'This account is bound to another device. Ask your admin to reset device binding.',
        });
      }
    }

    const token = jwt.sign(
      { id: user._id, role: user.role, collegeId: user.collegeId },
      getJwtSecret(),
      { expiresIn: process.env.JWT_EXPIRES_IN || '7d' }
    );

    res.json({
      success: true,
      token,
      user: formatUserResponse(user),
    });
    warmFaceService();
  } catch (err) {
    console.error('Login error:', err);
    res.status(500).json({ success: false, message: 'Server error during login.' });
  }
});

/**
 * POST /api/auth/forgot-password
 * Step 1: Verify collegeId + registered email (+ bound device for students) and issue a 10m reset token.
 */
router.post('/forgot-password', authActionLimiter, async (req, res) => {
  try {
    const { collegeId, email, deviceId } = req.body;
    if (!collegeId || !email) {
      return res.status(400).json({
        success: false,
        message: 'College ID and registered email are required.',
      });
    }

    const cleanId = collegeId.toString().trim().toUpperCase();
    const cleanEmail = email.toString().trim().toLowerCase();

    const user = await User.findOne({ collegeId: cleanId, email: cleanEmail });
    if (!user) {
      return res.status(404).json({
        success: false,
        message: 'No account matches that ID and email.',
      });
    }

    if (user.role === 'student' && user.boundDeviceId && deviceId && user.boundDeviceId !== deviceId) {
      return res.status(403).json({
        success: false,
        message: 'Password reset must be done from your bound phone (or ask admin to reset device).',
      });
    }

    const resetToken = jwt.sign(
      { id: user._id, purpose: 'password_reset' },
      getJwtSecret(),
      { expiresIn: '10m' }
    );

    res.json({
      success: true,
      resetToken,
      message: 'Identity verified. Enter your new password.',
    });
  } catch (err) {
    console.error('Forgot password error:', err);
    res.status(500).json({ success: false, message: 'Server error verifying account.' });
  }
});

/**
 * POST /api/auth/reset-password
 * Step 2: Update password using the verified reset token.
 */
router.post('/reset-password', authActionLimiter, async (req, res) => {
  try {
    const { resetToken, newPassword } = req.body;
    if (!resetToken || !newPassword) {
      return res.status(400).json({
        success: false,
        message: 'Reset token and new password are required.',
      });
    }

    if (newPassword.toString().length < 6) {
      return res.status(400).json({
        success: false,
        message: 'New password must be at least 6 characters.',
      });
    }

    let decoded;
    try {
      decoded = jwt.verify(resetToken, getJwtSecret());
    } catch {
      return res.status(401).json({
        success: false,
        message: 'Reset session expired. Please verify your details again.',
      });
    }

    if (decoded.purpose !== 'password_reset') {
      return res.status(400).json({ success: false, message: 'Invalid reset token.' });
    }

    const user = await User.findById(decoded.id);
    if (!user) {
      return res.status(404).json({ success: false, message: 'Account not found.' });
    }

    user.passwordHash = await bcrypt.hash(newPassword.toString(), 10);
    await user.save();

    await AuditLog.create({
      actorId: user._id,
      action: 'PASSWORD_RESET',
      targetId: user._id.toString(),
      details: { collegeId: user.collegeId },
    });

    res.json({
      success: true,
      message: 'Password updated! You can now sign in.',
    });
  } catch (err) {
    console.error('Reset password error:', err);
    res.status(500).json({ success: false, message: 'Server error resetting password.' });
  }
});

/**
 * POST /api/devices/register
 * Bind device public key & ID (FR-2).
 */
router.post('/devices/register', authenticate, async (req, res) => {
  try {
    const { deviceId, devicePublicKey } = req.body;
    if (!deviceId) {
      return res.status(400).json({ success: false, message: 'deviceId is required.' });
    }

    const user = req.user;
    if (user.boundDeviceId && user.boundDeviceId !== deviceId) {
      return res.status(403).json({
        success: false,
        message: 'Account is already bound to a different device.',
      });
    }

    user.boundDeviceId = deviceId;
    if (devicePublicKey) user.devicePublicKey = devicePublicKey;
    await user.save();

    res.json({ success: true, message: 'Device successfully bound.', boundDeviceId: user.boundDeviceId });
  } catch (err) {
    res.status(500).json({ success: false, message: err.message });
  }
});

/**
 * GET /api/auth/me
 * Current user profile.
 */
router.get('/me', authenticate, async (req, res) => {
  res.json({
    success: true,
    user: formatUserResponse(req.user),
  });
});

module.exports = router;
