const mongoose = require('mongoose');

const sessionSchema = new mongoose.Schema(
  {
    courseId: {
      type: mongoose.Schema.Types.ObjectId,
      ref: 'Course',
      required: true,
    },
    teacherId: {
      type: mongoose.Schema.Types.ObjectId,
      ref: 'User',
      required: true,
    },
    semester: {
      type: Number,
      required: true,
      default: 7,
    },
    division: {
      type: String,
      required: true,
      default: 'A',
    },
    period: {
      type: Number,
      required: true,
      default: 1,
    },
    durationSeconds: {
      type: Number,
      default: 120,
    },
    startTime: {
      type: Date,
      default: Date.now,
    },
    endTime: {
      type: Date,
      default: null,
    },
    status: {
      type: String,
      enum: ['active', 'reviewing', 'closed'],
      default: 'active',
    },
    // Secret key for HMAC rotating token calculation
    secretKeyEncrypted: {
      type: String,
      required: true,
    },
    windowSeconds: {
      type: Number,
      default: 20,
    },
  },
  { timestamps: true }
);

sessionSchema.index({ teacherId: 1, status: 1, startTime: -1 });
sessionSchema.index({ courseId: 1, division: 1, status: 1, startTime: -1 });
sessionSchema.index({ teacherId: 1, courseId: 1, status: 1 });

module.exports = mongoose.model('Session', sessionSchema);
