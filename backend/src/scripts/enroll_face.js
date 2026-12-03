require('dotenv').config({ path: __dirname + '/../../.env' });
const mongoose = require('mongoose');
const fs = require('fs');
const path = require('path');
const axios = require('axios');
const User = require('../models/User');

const PHOTOS_DIR = path.resolve(__dirname, '../../enrolled_photos');

function getFaceServiceUrl() {
  let url = process.env.FACE_SERVICE_URL || 'http://127.0.0.1:8000';
  if (!url.startsWith('http://') && !url.startsWith('https://')) {
    url = `http://${url}`;
  }
  return url;
}

async function enrollOne(collegeId, photoPath, faceUrl) {
  const cleanId = collegeId.trim().toUpperCase();
  const student = await User.findOne({ collegeId: cleanId });
  if (!student) {
    console.warn(`[Skip] User ${cleanId} not found in MongoDB.`);
    return;
  }

  const base64Image = fs.readFileSync(photoPath).toString('base64');
  const res = await axios.post(
    `${faceUrl}/extract-embedding`,
    { imageBase64: base64Image },
    { timeout: 30000 }
  );

  student.faceEmbedding = res.data.embedding;
  student.referencePhotoBase64 = res.data.thumbnailBase64 || base64Image;
  await student.save();

  console.log(`[OK] Enrolled ${student.name} (${student.collegeId}) from ${path.basename(photoPath)}`);
}

async function main() {
  await mongoose.connect(process.env.MONGO_URI);
  const faceUrl = getFaceServiceUrl();

  const [, , argId, argPath] = process.argv;
  if (argId && argPath) {
    if (!fs.existsSync(argPath)) {
      console.error('Photo file not found:', argPath);
      process.exit(1);
    }
    await enrollOne(argId, argPath, faceUrl);
  } else {
    if (!fs.existsSync(PHOTOS_DIR)) {
      console.error('Folder not found:', PHOTOS_DIR);
      process.exit(1);
    }
    const files = fs.readdirSync(PHOTOS_DIR).filter((f) => /\.(jpe?g|png|webp)$/i.test(f));
    if (files.length === 0) {
      console.log('No image files found in:', PHOTOS_DIR);
      process.exit(0);
    }
    for (const file of files) {
      const collegeId = path.parse(file).name.toUpperCase();
      try {
        await enrollOne(collegeId, path.join(PHOTOS_DIR, file), faceUrl);
      } catch (err) {
        console.error(`[Fail] ${file}:`, err.response?.data?.detail || err.message);
      }
    }
  }

  await mongoose.disconnect();
}

main().catch((err) => {
  console.error('Enroll failed:', err.message);
  process.exit(1);
});
