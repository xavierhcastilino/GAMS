require('dotenv').config({ path: __dirname + '/../../.env' });
const mongoose = require('mongoose');
const bcrypt = require('bcryptjs');
const crypto = require('crypto');
const dns = require('dns');

try {
  dns.setServers(['8.8.8.8', '1.1.1.1']);
} catch (e) {}

const User = require('../models/User');
const Course = require('../models/Course');
const Session = require('../models/Session');
const Attendance = require('../models/Attendance');
const AuditLog = require('../models/AuditLog');

function generateMockEmbedding(seedValue, dim = 128) {
  const vec = [];
  let sumSq = 0;
  for (let i = 0; i < dim; i++) {
    const val = Math.sin(seedValue * (i + 1)) * Math.cos(i);
    vec.push(val);
    sumSq += val * val;
  }
  const norm = Math.sqrt(sumSq) || 1;
  return vec.map((v) => parseFloat((v / norm).toFixed(6)));
}

async function seedDatabase() {
  try {
    console.log('[Seed] Connecting to MongoDB...');
    await mongoose.connect(process.env.MONGO_URI);
    console.log('[Seed] Connected.');

    await User.deleteMany({});
    await Course.deleteMany({});
    await Session.deleteMany({});
    await Attendance.deleteMany({});
    await AuditLog.deleteMany({});
    console.log('[Seed] Previous collections cleared.');

    const defaultPasswordHash = await bcrypt.hash('password123', 10);

    // 1. Admin
    const admin = await User.create({
      collegeId: 'ADMIN01',
      name: 'System Administrator',
      email: 'admin@git.edu',
      passwordHash: defaultPasswordHash,
      role: 'admin',
      department: 'CSE',
      semester: 7,
    });

    // 2. Teacher
    const teacher = await User.create({
      collegeId: 'T101',
      name: 'Prof. Ananya Sen',
      email: 'ananya.sen@git.edu',
      passwordHash: defaultPasswordHash,
      role: 'teacher',
      department: 'CSE',
      semester: 7,
    });

    // 3. 7th Semester Students (Division A)
    const studentSpecs = [
      { collegeId: '24CS407', name: 'Xavier Castilino', email: 'xavier.24cs407@git.edu', seed: 1.234 },
      { collegeId: '24CS400', name: 'Aditya Walvekar', email: 'aditya.24cs400@git.edu', seed: 5.678 },
      { collegeId: '23CS043', name: 'Chetana Budavi', email: 'chetana.23cs043@git.edu', seed: 9.101 },
      { collegeId: '23CS024', name: 'Anushka Mandolkar', email: 'anushka.23cs024@git.edu', seed: 3.456 },
    ];

    const students = [];
    for (const s of studentSpecs) {
      const created = await User.create({
        collegeId: s.collegeId,
        name: s.name,
        email: s.email,
        passwordHash: defaultPasswordHash,
        role: 'student',
        department: 'CSE',
        semester: 7,
        division: 'A',
        boundDeviceId: null,
        faceEmbedding: generateMockEmbedding(s.seed),
        enrolledBy: admin._id,
      });
      students.push(created);
    }

    const [s1, s2, s3, s4] = students;

    // 4. 7th Semester Courses with explicit student enrollment (including electives)
    const cs701 = await Course.create({
      code: 'CS701',
      name: 'Cloud Computing & Distributed Systems',
      department: 'CSE',
      semester: 7,
      divisions: ['A', 'B'],
      totalAssignedSessions: 45,
      teacherIds: [teacher._id],
      studentIds: [s1._id, s2._id, s3._id, s4._id],
    });

    const cs702 = await Course.create({
      code: 'CS702',
      name: 'Machine Learning & Pattern Recognition',
      department: 'CSE',
      semester: 7,
      divisions: ['A', 'B'],
      totalAssignedSessions: 40,
      teacherIds: [teacher._id],
      studentIds: [s1._id, s2._id, s3._id, s4._id],
    });

    const cs703 = await Course.create({
      code: 'CS703',
      name: 'Cyber Security & Cryptography (Elective)',
      department: 'CSE',
      semester: 7,
      divisions: ['A'],
      totalAssignedSessions: 36,
      teacherIds: [teacher._id],
      studentIds: [s1._id, s3._id],
    });

    const cs704 = await Course.create({
      code: 'CS704',
      name: 'Internet of Things (Elective)',
      department: 'CSE',
      divisions: ['A'],
      semester: 7,
      totalAssignedSessions: 30,
      teacherIds: [teacher._id],
      studentIds: [s2._id, s4._id],
    });

    // 5. Seed one past closed session so History & Attendance % work immediately
    const yesterday = new Date(Date.now() - 24 * 60 * 60 * 1000);
    const pastSession = await Session.create({
      courseId: cs701._id,
      teacherId: teacher._id,
      semester: 7,
      division: 'A',
      period: 1,
      durationSeconds: 120,
      startTime: yesterday,
      endTime: new Date(yesterday.getTime() + 120000),
      status: 'closed',
      secretKeyEncrypted: crypto.randomBytes(32).toString('hex'),
      windowSeconds: 20,
    });

    await Attendance.insertMany([
      { sessionId: pastSession._id, studentId: s1._id, status: 'present', matchScore: 0.78, markedAt: yesterday },
      { sessionId: pastSession._id, studentId: s2._id, status: 'present', matchScore: 0.81, markedAt: yesterday },
      { sessionId: pastSession._id, studentId: s3._id, status: 'manual', matchScore: 1.0, reviewReason: 'Audio decode issue', reviewedBy: teacher._id, markedAt: yesterday },
      { sessionId: pastSession._id, studentId: s4._id, status: 'absent', matchScore: 0.0, markedAt: yesterday },
    ]);

    console.log('========================================================');
    console.log('SEED COMPLETED: 7th Semester CSE');
    console.log('Password for all accounts: password123');
    console.log('  Teacher: T101 (Prof. Ananya Sen)');
    console.log('  Students (Sem 7, Div A):');
    console.log('    24CS407 (Xavier Castilino)  -> CS701, CS702, CS703');
    console.log('    24CS400 (Aditya Walvekar)   -> CS701, CS702, CS704');
    console.log('    23CS043 (Chetana Budavi)    -> CS701, CS702, CS703');
    console.log('    23CS024 (Anushka Mandolkar) -> CS701, CS702, CS704');
    console.log(`  Sample closed session created for ${cs701.code}`);
    console.log('========================================================');

    await mongoose.disconnect();
    process.exit(0);
  } catch (err) {
    console.error('[Seed Error]:', err);
    process.exit(1);
  }
}

seedDatabase();
