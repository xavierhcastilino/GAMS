require('dotenv').config({ path: __dirname + '/../../.env' });
const mongoose = require('mongoose');
const User = require('../models/User');

async function resetDevice() {
  const collegeId = process.argv[2];
  if (!collegeId) {
    console.error('Usage: node src/scripts/reset_device.js <collegeId>');
    process.exit(1);
  }

  await mongoose.connect(process.env.MONGO_URI);
  const user = await User.findOne({ collegeId: collegeId.trim().toUpperCase() });
  if (!user) {
    console.error('User not found:', collegeId);
    process.exit(1);
  }

  user.boundDeviceId = null;
  user.devicePublicKey = null;
  await user.save();
  console.log(`Device binding cleared for ${user.collegeId}.`);
  await mongoose.disconnect();
}

resetDevice().catch((err) => {
  console.error('Reset failed:', err.message);
  process.exit(1);
});
