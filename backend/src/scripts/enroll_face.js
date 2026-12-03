require('dotenv').config({ path: __dirname + '/../../.env' });
const mongoose = require('mongoose');
const fs = require('fs');
const axios = require('axios');
const User = require('../models/User');

async function enrollFace() {
  const [, , collegeId, photoPath] = process.argv;
  if (!collegeId || !photoPath) {
    console.error('Usage: node src/scripts/enroll_face.js <collegeId> <photoPath>');
    process.exit(1);
  }
  if (!fs.existsSync(photoPath)) {
    console.error('Photo file not found:', photoPath);
    process.exit(1);
  }

  await mongoose.connect(process.env.MONGO_URI);
  const student = await User.findOne({ collegeId: collegeId.trim().toUpperCase() });
  if (!student) {
    console.error('User not found:', collegeId);
    process.exit(1);
  }

  const base64Image = fs.readFileSync(photoPath).toString('base64');
  let faceUrl = process.env.FACE_SERVICE_URL || 'http://127.0.0.1:8000';
  if (!faceUrl.startsWith('http://') && !faceUrl.startsWith('https://')) {
    faceUrl = `http://${faceUrl}`;
  }

  const res = await axios.post(`${faceUrl}/extract-embedding`, { imageBase64: base64Image }, { timeout: 30000 });
  student.faceEmbedding = res.data.embedding;
  student.referencePhotoBase64 = base64Image;
  await student.save();

  console.log(`Enrolled face (${res.data.embedding.length}-dim) for ${student.name} (${student.collegeId}).`);
  await mongoose.disconnect();
}

enrollFace().catch((err) => {
  console.error('Enroll failed:', err.message);
  process.exit(1);
});
